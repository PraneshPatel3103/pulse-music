package com.pulse.music;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

public class MainActivity extends Activity {
  private WebView web;
  private final Handler h = new Handler(Looper.getMainLooper());
  private boolean visible;

  private final Runnable poll = new Runnable() {
    @Override public void run() {
      PlayerService p = PlayerService.inst;
      if (p != null && p.cur() != null) {
        web.evaluateJavascript("window.onNative&&onNative(" + p.stateJson() + ")", null);
      }
      if (visible) h.postDelayed(this, 400);
    }
  };

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    getWindow().setStatusBarColor(Color.BLACK);
    getWindow().setNavigationBarColor(Color.BLACK);
    web = new WebView(this);
    web.setBackgroundColor(Color.BLACK);
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    s.setMediaPlaybackRequiresUserGesture(false);
    s.setAllowFileAccess(true);
    s.setAllowUniversalAccessFromFileURLs(true);
    web.addJavascriptInterface(new Bridge(), "Android");
    web.setWebViewClient(new WebViewClient() {
      @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
        openExternal(r.getUrl().toString());
        return true;
      }
    });
    web.setWebChromeClient(new WebChromeClient());
    setContentView(web);
    web.loadUrl("file:///android_asset/index.html");

    if (Build.VERSION.SDK_INT >= 33) {
      requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
    }
  }

  private void openExternal(String url) {
    try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) { }
  }

  @Override protected void onStart() {
    super.onStart();
    visible = true;
    PlayerService.setAppVisible(true);
    h.post(poll);
  }

  @Override protected void onStop() {
    visible = false;
    PlayerService.setAppVisible(false);
    super.onStop();
  }

  @Override public void onBackPressed() {
    web.evaluateJavascript("window.onBack ? window.onBack() : false", v -> {
      if (!"true".equals(v)) moveTaskToBack(true); // keep playing, show the island
    });
  }

  /** Asks once for "display over other apps" so the island can appear. */
  private void askOverlayOnce() {
    if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)) return;
    SharedPreferences p = getSharedPreferences("app", MODE_PRIVATE);
    if (p.getBoolean("askedOverlay", false)) return;
    p.edit().putBoolean("askedOverlay", true).apply();
    new AlertDialog.Builder(this)
        .setTitle("Turn on the music island?")
        .setMessage("When you leave Pulse, a small island at the top of the screen shows the song with controls. "
            + "Allow \"Display over other apps\" for Pulse on the next screen.")
        .setPositiveButton("Allow", (d, w) -> openOverlaySettings())
        .setNegativeButton("Not now", null)
        .show();
  }

  private void openOverlaySettings() {
    try {
      startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
          Uri.parse("package:" + getPackageName())));
    } catch (Exception ignored) { }
  }

  private void startPlayer(String json, int index) {
    PlayerService p = PlayerService.inst;
    if (p != null) { p.setQueue(json, index); return; }
    PlayerService.pendingJson = json;
    PlayerService.pendingIndex = index;
    Intent i = new Intent(this, PlayerService.class);
    if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
  }

  class Bridge {
    @JavascriptInterface public void playQueue(String json, int index) {
      h.post(() -> { startPlayer(json, index); askOverlayOnce(); });
    }
    @JavascriptInterface public void toggle() { h.post(() -> { if (PlayerService.inst != null) PlayerService.inst.toggle(); }); }
    @JavascriptInterface public void next() { h.post(() -> { if (PlayerService.inst != null) PlayerService.inst.next(); }); }
    @JavascriptInterface public void prev() { h.post(() -> { if (PlayerService.inst != null) PlayerService.inst.prev(); }); }
    @JavascriptInterface public void seek(double ms) { h.post(() -> { if (PlayerService.inst != null) PlayerService.inst.seek((long) ms); }); }
    @JavascriptInterface public void setRepeat(boolean r) { h.post(() -> { if (PlayerService.inst != null) PlayerService.inst.repeat = r; }); }
    @JavascriptInterface public void open(String url) { h.post(() -> openExternal(url)); }
    @JavascriptInterface public void islandSettings() { h.post(MainActivity.this::openOverlaySettings); }
    @JavascriptInterface public void batterySettings() {
      h.post(() -> {
        try {
          startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
              Uri.parse("package:" + getPackageName())));
        } catch (Exception ignored) { }
      });
    }
  }
}
