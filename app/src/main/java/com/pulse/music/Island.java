package com.pulse.music;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * A Dynamic-Island-style floating pill shown at the top of the screen while Pulse is minimised.
 * Tap = expand, tap the song in the expanded card = open app, drag the small pill to move it.
 */
class Island {
  private final PlayerService s;
  private final WindowManager wm;
  private final SharedPreferences prefs;
  private final float d;
  private final Handler h = new Handler(Looper.getMainLooper());

  private FrameLayout root;
  private LinearLayout compact, full;
  private ImageView cArt, fArt;
  private Bars cBars, fBars;
  private TextView fTitle, fArtist, tCur, tEnd;
  private Progress prog;
  private Glyph bPrev, bPlay, bNext;
  private WindowManager.LayoutParams lp;
  private boolean added, expanded;
  private final Runnable tick = new Runnable() {
    @Override public void run() { paint(); if (added) h.postDelayed(this, 500); }
  };
  private final Runnable autoCollapse = () -> setExpanded(false);

  Island(PlayerService s) {
    this.s = s;
    wm = (WindowManager) s.getSystemService(Context.WINDOW_SERVICE);
    prefs = s.getSharedPreferences("island", Context.MODE_PRIVATE);
    d = s.getResources().getDisplayMetrics().density;
  }

  private int dp(float v) { return Math.round(v * d); }

  private static GradientDrawable pill(int color, float radius) {
    GradientDrawable g = new GradientDrawable();
    g.setColor(color);
    g.setCornerRadius(radius);
    return g;
  }

  private ImageView art(int size, float radius) {
    ImageView iv = new ImageView(s);
    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
    iv.setBackground(pill(0xFF2C2C2E, radius));
    iv.setClipToOutline(true);
    iv.setLayoutParams(new LinearLayout.LayoutParams(size, size));
    return iv;
  }

  private void build() {
    root = new FrameLayout(s);

    // compact pill
    compact = new LinearLayout(s);
    compact.setOrientation(LinearLayout.HORIZONTAL);
    compact.setGravity(Gravity.CENTER_VERTICAL);
    compact.setPadding(dp(6), dp(5), dp(12), dp(5));
    compact.setBackground(pill(0xFF000000, dp(19)));
    cArt = art(dp(26), dp(13));
    compact.addView(cArt);
    View gap = new View(s);
    compact.addView(gap, new LinearLayout.LayoutParams(dp(72), 1));
    cBars = new Bars(s);
    compact.addView(cBars, new LinearLayout.LayoutParams(dp(22), dp(16)));
    root.addView(compact, new FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

    // expanded card
    full = new LinearLayout(s);
    full.setOrientation(LinearLayout.VERTICAL);
    full.setPadding(dp(18), dp(16), dp(18), dp(14));
    full.setBackground(pill(0xFF000000, dp(34)));
    full.setVisibility(View.GONE);

    LinearLayout top = new LinearLayout(s);
    top.setGravity(Gravity.CENTER_VERTICAL);
    fArt = art(dp(54), dp(12));
    top.addView(fArt);
    LinearLayout col = new LinearLayout(s);
    col.setOrientation(LinearLayout.VERTICAL);
    col.setPadding(dp(12), 0, dp(8), 0);
    fTitle = text(16, 0xFFFFFFFF, true);
    fArtist = text(14, 0xFF9A9AA0, false);
    col.addView(fTitle); col.addView(fArtist);
    top.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    fBars = new Bars(s);
    top.addView(fBars, new LinearLayout.LayoutParams(dp(26), dp(20)));
    View.OnClickListener open = v -> {
      try {
        s.startActivity(new android.content.Intent(s, MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP));
      } catch (Exception ignored) { }
    };
    fArt.setOnClickListener(open);
    col.setOnClickListener(open);
    full.addView(top);

    LinearLayout pr = new LinearLayout(s);
    pr.setGravity(Gravity.CENTER_VERTICAL);
    pr.setPadding(0, dp(14), 0, 0);
    tCur = text(11, 0xFF9A9AA0, false);
    tEnd = text(11, 0xFF9A9AA0, false);
    prog = new Progress(s);
    pr.addView(tCur);
    LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, dp(16), 1f);
    plp.setMargins(dp(10), 0, dp(10), 0);
    pr.addView(prog, plp);
    pr.addView(tEnd);
    full.addView(pr);

    LinearLayout ctr = new LinearLayout(s);
    ctr.setGravity(Gravity.CENTER);
    ctr.setPadding(0, dp(8), 0, 0);
    bPrev = new Glyph(s, Glyph.PREV); bPlay = new Glyph(s, Glyph.PAUSE); bNext = new Glyph(s, Glyph.NEXT);
    ctr.addView(bPrev, new LinearLayout.LayoutParams(dp(56), dp(44)));
    ctr.addView(bPlay, new LinearLayout.LayoutParams(dp(72), dp(48)));
    ctr.addView(bNext, new LinearLayout.LayoutParams(dp(56), dp(44)));
    bPrev.setOnClickListener(v -> { s.prev(); bump(); });
    bPlay.setOnClickListener(v -> { s.toggle(); bump(); });
    bNext.setOnClickListener(v -> { s.next(); bump(); });
    full.addView(ctr);

    root.addView(full, new FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

    // tap to expand, drag to move
    compact.setOnTouchListener(new View.OnTouchListener() {
      float rx, ry; int sx, sy; boolean moved;
      @Override public boolean onTouch(View v, MotionEvent e) {
        switch (e.getActionMasked()) {
          case MotionEvent.ACTION_DOWN:
            rx = e.getRawX(); ry = e.getRawY(); sx = lp.x; sy = lp.y; moved = false; return true;
          case MotionEvent.ACTION_MOVE:
            float dx = e.getRawX() - rx, dy = e.getRawY() - ry;
            if (Math.abs(dx) + Math.abs(dy) > dp(8)) moved = true;
            if (moved) { lp.x = sx + (int) dx; lp.y = Math.max(0, sy + (int) dy); wm.updateViewLayout(root, lp); }
            return true;
          case MotionEvent.ACTION_UP:
            if (moved) prefs.edit().putInt("x", lp.x).putInt("y", lp.y).apply();
            else setExpanded(true);
            return true;
        }
        return false;
      }
    });
    // tap the dark area outside the card collapses it
    root.setOnTouchListener((v, e) -> {
      if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) setExpanded(false);
      return false;
    });

    int type = Build.VERSION.SDK_INT >= 26
        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        : WindowManager.LayoutParams.TYPE_PHONE;
    lp = new WindowManager.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, type,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT);
    lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
    if (Build.VERSION.SDK_INT >= 28) {
      lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
    }
    lp.x = prefs.getInt("x", 0);
    lp.y = prefs.getInt("y", dp(6));
  }

  private TextView text(int sp, int color, boolean bold) {
    TextView t = new TextView(s);
    t.setTextSize(sp);
    t.setTextColor(color);
    t.setSingleLine(true);
    t.setEllipsize(TextUtils.TruncateAt.END);
    if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
    return t;
  }

  private void bump() {
    h.removeCallbacks(autoCollapse);
    h.postDelayed(autoCollapse, 6000);
    paint();
  }

  private void setExpanded(boolean e) {
    if (!added || expanded == e) return;
    expanded = e;
    h.removeCallbacks(autoCollapse);
    if (e) {
      lp.width = s.getResources().getDisplayMetrics().widthPixels - dp(20);
      lp.x = 0;
      compact.setVisibility(View.GONE);
      full.setVisibility(View.VISIBLE);
      wm.updateViewLayout(root, lp);
      full.setPivotX(lp.width / 2f);
      full.setPivotY(0);
      full.setScaleX(0.35f); full.setScaleY(0.2f); full.setAlpha(0f);
      full.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(320)
          .setInterpolator(new OvershootInterpolator(1.1f)).start();
      h.postDelayed(autoCollapse, 6000);
    } else {
      full.animate().scaleX(0.35f).scaleY(0.2f).alpha(0f).setDuration(200).withEndAction(() -> {
        if (!added) return;
        full.setVisibility(View.GONE);
        compact.setVisibility(View.VISIBLE);
        compact.setScaleX(0.7f); compact.setAlpha(0f);
        compact.animate().scaleX(1f).alpha(1f).setDuration(200).start();
        lp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
        lp.x = prefs.getInt("x", 0);
        wm.updateViewLayout(root, lp);
      }).start();
    }
    paint();
  }

  void refresh() {
    boolean want = !PlayerService.appVisible && s.cur() != null && canDraw();
    if (want && !added) show();
    else if (!want && added) hide();
    else if (added) paint();
  }

  private boolean canDraw() {
    return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(s);
  }

  private void show() {
    if (root == null) build();
    expanded = false;
    compact.setVisibility(View.VISIBLE);
    full.setVisibility(View.GONE);
    lp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
    lp.x = prefs.getInt("x", 0);
    try { wm.addView(root, lp); added = true; } catch (Exception e) { return; }
    compact.setScaleX(0.4f); compact.setAlpha(0f);
    compact.animate().scaleX(1f).alpha(1f).setDuration(260)
        .setInterpolator(new OvershootInterpolator(1.4f)).start();
    h.post(tick);
  }

  void hide() {
    h.removeCallbacks(tick);
    h.removeCallbacks(autoCollapse);
    if (added) { try { wm.removeView(root); } catch (Exception ignored) { } }
    added = false;
  }

  private static String fmt(long ms) {
    long t = Math.max(0, ms / 1000);
    return (t / 60) + ":" + (t % 60 < 10 ? "0" : "") + (t % 60);
  }

  private void paint() {
    if (!added) return;
    PlayerService.Track t = s.cur();
    if (t == null) return;
    cArt.setImageBitmap(s.artBmp);
    fArt.setImageBitmap(s.artBmp);
    fTitle.setText(t.title);
    fArtist.setText(t.full ? t.artist : t.artist + " · preview");
    long p = s.pos(), du = s.dur();
    tCur.setText(fmt(p));
    tEnd.setText("-" + fmt(du - p));
    prog.set(du > 0 ? (float) p / du : 0f);
    cBars.set(s.wantPlay, s.artColor);
    fBars.set(s.wantPlay, s.artColor);
    bPlay.setKind(s.wantPlay ? Glyph.PAUSE : Glyph.PLAY);
  }

  // ---------- tiny custom views ----------

  /** Animated equaliser bars, tinted with the album-art colour. */
  static class Bars extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean on;
    private final RectF r = new RectF();
    Bars(Context c) { super(c); }
    void set(boolean playing, int color) {
      p.setColor(color);
      if (playing != on) { on = playing; }
      invalidate();
    }
    @Override protected void onDraw(Canvas c) {
      int n = 4;
      float w = getWidth(), hgt = getHeight(), bw = w / (n * 1.8f), gap = (w - bw * n) / (n - 1);
      double t = System.currentTimeMillis() / 1000.0;
      for (int i = 0; i < n; i++) {
        float f = on ? (float) (0.35 + 0.65 * Math.abs(Math.sin(t * (3.1 + i * 0.9) + i * 1.7))) : 0.22f;
        float bh = hgt * f, x = i * (bw + gap);
        r.set(x, (hgt - bh) / 2, x + bw, (hgt + bh) / 2);
        c.drawRoundRect(r, bw / 2, bw / 2, p);
      }
      if (on) postInvalidateOnAnimation();
    }
  }

  /** Thin rounded progress track. */
  static class Progress extends View {
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG), fg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float v;
    private final RectF r = new RectF();
    Progress(Context c) { super(c); bg.setColor(0x40FFFFFF); fg.setColor(0xFFFFFFFF); }
    void set(float f) { v = Math.max(0, Math.min(1, f)); invalidate(); }
    @Override protected void onDraw(Canvas c) {
      float hh = getHeight() / 2f, th = getResources().getDisplayMetrics().density * 4;
      r.set(0, hh - th / 2, getWidth(), hh + th / 2);
      c.drawRoundRect(r, th, th, bg);
      r.right = getWidth() * v;
      c.drawRoundRect(r, th, th, fg);
    }
  }

  /** Play / pause / previous / next icons drawn as shapes. */
  static class Glyph extends View {
    static final int PLAY = 0, PAUSE = 1, PREV = 2, NEXT = 3;
    private int kind;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    Glyph(Context c, int k) { super(c); kind = k; p.setColor(0xFFFFFFFF); setClickable(true); }
    void setKind(int k) { if (k != kind) { kind = k; invalidate(); } }
    @Override protected void onDraw(Canvas c) {
      float cx = getWidth() / 2f, cy = getHeight() / 2f, s = Math.min(getWidth(), getHeight()) * 0.30f;
      path.reset();
      if (kind == PLAY) {
        path.moveTo(cx - s * 0.75f, cy - s); path.lineTo(cx + s, cy); path.lineTo(cx - s * 0.75f, cy + s); path.close();
        c.drawPath(path, p);
      } else if (kind == PAUSE) {
        float w = s * 0.55f;
        c.drawRoundRect(cx - s * 0.85f, cy - s, cx - s * 0.85f + w, cy + s, 4, 4, p);
        c.drawRoundRect(cx + s * 0.85f - w, cy - s, cx + s * 0.85f, cy + s, 4, 4, p);
      } else {
        float dir = kind == NEXT ? 1 : -1, ss = s * 0.75f;
        for (int i = 0; i < 2; i++) {
          float x0 = cx + dir * (i == 0 ? -ss * 1.1f : 0);
          path.moveTo(x0, cy - ss); path.lineTo(x0 + dir * ss * 1.1f, cy); path.lineTo(x0, cy + ss); path.close();
        }
        c.drawPath(path, p);
      }
    }
  }
}
