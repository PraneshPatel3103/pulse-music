package com.pulse.music;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Plays music in the background, shows lock-screen / notification controls and the island. */
public class PlayerService extends Service implements MediaPlayer.OnPreparedListener,
    MediaPlayer.OnCompletionListener, MediaPlayer.OnErrorListener {

  static PlayerService inst;
  static boolean appVisible = true;
  static String pendingJson;
  static int pendingIndex;

  static class Track {
    String id, title, artist, art, src;
    boolean full;
  }

  private static final String CH = "playback";
  private static final int NID = 7;

  final List<Track> queue = new ArrayList<>();
  int index = -1;
  boolean repeat;
  boolean wantPlay;
  private boolean prepared, foreground, resumeOnGain;
  private MediaPlayer mp;
  private MediaSession session;
  Bitmap artBmp;
  int artColor = 0xFFFA2D48;
  private String artFor;
  private Island island;
  private final Handler h = new Handler(Looper.getMainLooper());
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private AudioManager am;
  private AudioFocusRequest focusReq;
  private NotificationManager nm;

  private final BroadcastReceiver noisy = new BroadcastReceiver() {
    @Override public void onReceive(Context c, Intent i) { pause(); }
  };

  private final AudioManager.OnAudioFocusChangeListener focus = change -> {
    if (change == AudioManager.AUDIOFOCUS_LOSS) { resumeOnGain = false; pause(); }
    else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
        || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
      if (wantPlay) { resumeOnGain = true; pause(); }
    } else if (change == AudioManager.AUDIOFOCUS_GAIN && resumeOnGain) {
      resumeOnGain = false; play();
    }
  };

  @Override public IBinder onBind(Intent i) { return null; }

  @Override public void onCreate() {
    super.onCreate();
    inst = this;
    am = (AudioManager) getSystemService(AUDIO_SERVICE);
    nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
    if (Build.VERSION.SDK_INT >= 26) {
      NotificationChannel ch = new NotificationChannel(CH, "Now playing", NotificationManager.IMPORTANCE_LOW);
      ch.setShowBadge(false);
      ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
      nm.createNotificationChannel(ch);
    }
    session = new MediaSession(this, "Pulse");
    session.setCallback(new MediaSession.Callback() {
      @Override public void onPlay() { play(); }
      @Override public void onPause() { pause(); }
      @Override public void onSkipToNext() { next(); }
      @Override public void onSkipToPrevious() { prev(); }
      @Override public void onSeekTo(long pos) { seek(pos); }
      @Override public void onStop() { pause(); }
    });
    session.setActive(true);
    registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
    island = new Island(this);
  }

  @Override public int onStartCommand(Intent intent, int flags, int startId) {
    goForeground();
    String a = intent == null ? null : intent.getAction();
    if ("prev".equals(a)) prev();
    else if ("toggle".equals(a)) toggle();
    else if ("next".equals(a)) next();
    if (pendingJson != null) {
      String j = pendingJson; pendingJson = null;
      setQueue(j, pendingIndex);
    }
    return START_NOT_STICKY;
  }

  // ---------- queue & playback ----------
  void setQueue(String json, int i) {
    queue.clear();
    try {
      JSONArray arr = new JSONArray(json);
      for (int k = 0; k < arr.length(); k++) {
        JSONObject o = arr.getJSONObject(k);
        Track t = new Track();
        t.id = o.optString("id"); t.title = o.optString("title");
        t.artist = o.optString("artist"); t.art = o.optString("art");
        t.src = o.optString("src"); t.full = o.optBoolean("full", true);
        queue.add(t);
      }
    } catch (Exception ignored) { }
    if (!queue.isEmpty()) load(Math.max(0, Math.min(i, queue.size() - 1)));
  }

  Track cur() { return index >= 0 && index < queue.size() ? queue.get(index) : null; }

  private void load(int i) {
    index = i;
    Track t = cur();
    if (t == null) return;
    if (mp != null) { mp.release(); mp = null; }
    prepared = false;
    wantPlay = true;
    mp = new MediaPlayer();
    mp.setAudioAttributes(new AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
    mp.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
    mp.setOnPreparedListener(this);
    mp.setOnCompletionListener(this);
    mp.setOnErrorListener(this);
    try {
      mp.setDataSource(t.src);
      mp.prepareAsync();
    } catch (Exception e) {
      h.postDelayed(this::next, 800);
    }
    loadArt(t);
    update();
  }

  @Override public void onPrepared(MediaPlayer p) {
    prepared = true;
    if (wantPlay) play(); else update();
  }

  @Override public void onCompletion(MediaPlayer p) {
    if (repeat && prepared) { mp.seekTo(0); mp.start(); }
    else next();
  }

  @Override public boolean onError(MediaPlayer p, int what, int extra) {
    prepared = false;
    h.postDelayed(this::next, 800);
    return true;
  }

  void play() {
    if (cur() == null) return;
    wantPlay = true;
    if (prepared && requestFocus()) mp.start();
    update();
  }

  void pause() {
    wantPlay = false;
    if (prepared && mp != null && mp.isPlaying()) mp.pause();
    update();
  }

  void toggle() { if (wantPlay) pause(); else play(); }

  void next() { if (!queue.isEmpty()) load((index + 1) % queue.size()); }

  void prev() {
    if (queue.isEmpty()) return;
    if (pos() > 3000) { seek(0); return; }
    load((index - 1 + queue.size()) % queue.size());
  }

  void seek(long ms) { if (prepared && mp != null) mp.seekTo((int) ms); update(); }

  long pos() { return prepared && mp != null ? mp.getCurrentPosition() : 0; }

  long dur() {
    if (!prepared || mp == null) return 0;
    int d = mp.getDuration();
    return Math.max(d, 0);
  }

  private boolean requestFocus() {
    int r;
    if (Build.VERSION.SDK_INT >= 26) {
      if (focusReq == null) {
        focusReq = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener(focus).build();
      }
      r = am.requestAudioFocus(focusReq);
    } else {
      r = am.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
    }
    return r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
  }

  // ---------- artwork ----------
  private void loadArt(Track t) {
    if (t.art == null || t.art.isEmpty()) { artBmp = null; artFor = null; return; }
    if (t.art.equals(artFor)) return;
    final String url = t.art;
    io.execute(() -> {
      Bitmap b = download(url);
      h.post(() -> {
        Track c = cur();
        if (c != null && url.equals(c.art)) {
          artBmp = b; artFor = url;
          artColor = b == null ? 0xFFFA2D48 : vivid(b);
          update();
        }
      });
    });
  }

  private static Bitmap download(String u) {
    try {
      HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
      c.setInstanceFollowRedirects(true);
      c.setConnectTimeout(8000); c.setReadTimeout(8000);
      try (InputStream in = c.getInputStream()) {
        Bitmap b = BitmapFactory.decodeStream(in);
        if (b == null) return null;
        int m = Math.max(b.getWidth(), b.getHeight());
        if (m > 512) b = Bitmap.createScaledBitmap(b, b.getWidth() * 512 / m, b.getHeight() * 512 / m, true);
        return b;
      }
    } catch (Exception e) { return null; }
  }

  /** Brightest saturated colour from the art, used for the island's sound bars. */
  private static int vivid(Bitmap b) {
    Bitmap s = Bitmap.createScaledBitmap(b, 12, 12, true);
    int best = 0xFFFA2D48; float score = -1;
    float[] hsv = new float[3];
    for (int y = 0; y < 12; y++) for (int x = 0; x < 12; x++) {
      int c = s.getPixel(x, y);
      android.graphics.Color.colorToHSV(c, hsv);
      float sc = hsv[1] * hsv[2];
      if (sc > score) { score = sc; best = c; }
    }
    if (score < 0.15f) return 0xFFFFFFFF;
    android.graphics.Color.colorToHSV(best, hsv);
    hsv[2] = Math.max(hsv[2], 0.85f);
    return android.graphics.Color.HSVToColor(hsv);
  }

  // ---------- session, notification, island ----------
  void update() {
    Track t = cur();
    if (t != null) {
      MediaMetadata.Builder m = new MediaMetadata.Builder()
          .putString(MediaMetadata.METADATA_KEY_TITLE, t.title)
          .putString(MediaMetadata.METADATA_KEY_ARTIST, t.artist)
          .putLong(MediaMetadata.METADATA_KEY_DURATION, dur());
      if (artBmp != null) m.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artBmp);
      session.setMetadata(m.build());
    }
    boolean playing = prepared && mp != null && mp.isPlaying();
    session.setPlaybackState(new PlaybackState.Builder()
        .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
            | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
            | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO)
        .setState(playing ? PlaybackState.STATE_PLAYING
                : (wantPlay ? PlaybackState.STATE_BUFFERING : PlaybackState.STATE_PAUSED),
            pos(), playing ? 1f : 0f)
        .build());
    if (foreground) nm.notify(NID, buildNotification());
    island.refresh();
  }

  private PendingIntent action(String a, int code) {
    Intent i = new Intent(this, PlayerService.class).setAction(a);
    return PendingIntent.getService(this, code, i,
        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  PendingIntent openApp() {
    Intent i = new Intent(this, MainActivity.class)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    return PendingIntent.getActivity(this, 9, i,
        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  private Notification buildNotification() {
    Track t = cur();
    Notification.Builder b = Build.VERSION.SDK_INT >= 26
        ? new Notification.Builder(this, CH) : new Notification.Builder(this);
    b.setSmallIcon(R.drawable.ic_note)
        .setContentTitle(t == null ? "Pulse" : t.title)
        .setContentText(t == null ? "" : t.artist)
        .setContentIntent(openApp())
        .setOngoing(true)
        .setShowWhen(false)
        .setVisibility(Notification.VISIBILITY_PUBLIC)
        .addAction(new Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_prev), "Previous", action("prev", 1)).build())
        .addAction(new Notification.Action.Builder(
            Icon.createWithResource(this, wantPlay ? R.drawable.ic_pause : R.drawable.ic_play),
            wantPlay ? "Pause" : "Play", action("toggle", 2)).build())
        .addAction(new Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_next), "Next", action("next", 3)).build())
        .setStyle(new Notification.MediaStyle()
            .setMediaSession(session.getSessionToken())
            .setShowActionsInCompactView(0, 1, 2));
    if (artBmp != null) b.setLargeIcon(artBmp);
    return b.build();
  }

  private void goForeground() {
    if (foreground) return;
    Notification n = buildNotification();
    if (Build.VERSION.SDK_INT >= 29) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
    else startForeground(NID, n);
    foreground = true;
  }

  static void setAppVisible(boolean v) {
    appVisible = v;
    if (inst != null) inst.island.refresh();
  }

  String stateJson() {
    return "{\"index\":" + index + ",\"playing\":" + wantPlay + ",\"pos\":" + pos()
        + ",\"dur\":" + dur() + "}";
  }

  @Override public void onTaskRemoved(Intent root) {
    if (!wantPlay) stopSelf();
  }

  @Override public void onDestroy() {
    island.hide();
    if (mp != null) mp.release();
    session.release();
    try { unregisterReceiver(noisy); } catch (Exception ignored) { }
    io.shutdownNow();
    inst = null;
    super.onDestroy();
  }
}
