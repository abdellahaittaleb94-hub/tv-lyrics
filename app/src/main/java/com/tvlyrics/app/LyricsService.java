package com.tvlyrics.app;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The heart of the app. Runs in the background as an accessibility service so it can:
 *  - draw the lyrics box on top of YouTube,
 *  - read what YouTube is playing (title + position),
 *  - listen to one remote button to open the control mode.
 */
public class LyricsService extends AccessibilityService {

    static LyricsService instance;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private SharedPreferences p;
    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private LinearLayout box;
    private TextView cur, nxt, hint;
    private MediaSessionManager msm;
    private ComponentName cn;
    private boolean listening;

    MediaController ctl;
    Lyrics.Result res;
    String nowTitle = "", nowPkg = "";
    private String key = "", message = "";
    private long msgUntil, lastKey;
    private double delay;
    private boolean control, hidden;
    private int slow;

    private final MediaController.Callback cb = new MediaController.Callback() {
        @Override public void onMetadataChanged(MediaMetadata m) { onMeta(); }
        @Override public void onSessionDestroyed() { detach(); refreshSessions(); }
    };
    private final MediaSessionManager.OnActiveSessionsChangedListener sl = this::pick;

    @Override
    protected void onServiceConnected() {
        instance = this;
        p = getSharedPreferences("tvlyrics", MODE_PRIVATE);
        cn = new ComponentName(this, MediaListener.class);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        msm = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
        buildOverlay();
        refreshSessions();
        h.post(tick);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }

    @Override
    public void onDestroy() {
        instance = null;
        h.removeCallbacksAndMessages(null);
        detach();
        try { if (listening) msm.removeOnActiveSessionsChangedListener(sl); } catch (Exception ignored) { }
        try { wm.removeView(box); } catch (Exception ignored) { }
        ex.shutdownNow();
        super.onDestroy();
    }

    /* ---------------- What is playing ---------------- */

    void refreshSessions() {
        try {
            if (!listening) { msm.addOnActiveSessionsChangedListener(sl, cn, h); listening = true; }
            pick(msm.getActiveSessions(cn));
        } catch (SecurityException e) {
            listening = false; // notification access not granted yet
        }
    }

    private void pick(List<MediaController> list) {
        if (list == null) return;
        MediaController best = null;
        for (MediaController c : list) {
            if (c.getPackageName().toLowerCase(Locale.US).contains("youtube")) { best = c; break; }
        }
        if (best == null) {
            for (MediaController c : list) {
                PlaybackState s = c.getPlaybackState();
                if (s != null && s.getState() == PlaybackState.STATE_PLAYING) { best = c; break; }
            }
        }
        if (best == null) return;
        if (ctl != null && ctl.getSessionToken().equals(best.getSessionToken())) return;
        detach();
        ctl = best;
        nowPkg = ctl.getPackageName();
        ctl.registerCallback(cb, h);
        onMeta();
    }

    private void detach() {
        if (ctl != null) {
            try { ctl.unregisterCallback(cb); } catch (Exception ignored) { }
            ctl = null;
        }
    }

    private static String str(MediaMetadata m, String a, String b) {
        String s = m.getString(a);
        if (s == null || s.isEmpty()) s = m.getString(b);
        return s == null ? "" : s;
    }

    private void onMeta() {
        if (ctl == null) return;
        MediaMetadata m = ctl.getMetadata();
        if (m == null) return;
        final String title = str(m, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        final String artist = str(m, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
        final double dur = m.getLong(MediaMetadata.METADATA_KEY_DURATION) / 1000.0;
        final String k = title + "|" + artist;
        if (title.isEmpty() || k.equals(key)) return;
        key = k;
        nowTitle = title;
        res = null;
        say("Searching lyrics…", 4000);
        ex.submit(() -> {
            Lyrics.Result r = null;
            try { r = Lyrics.find(title, artist, dur); } catch (Exception ignored) { }
            final Lyrics.Result found = r;
            h.post(() -> { if (k.equals(key)) setResult(found); });
        });
    }

    void setResult(Lyrics.Result r) {
        res = r;
        if (r == null) { say("No lyrics found for this video", 4000); return; }
        delay = p.getFloat("d_" + r.id, 0f);
        if (r.synced) say("", 0);
        else say("Lyrics found, but without timing — open the TV Lyrics app to read them", 6000);
    }

    /** Called from the app when the user picks lyrics by hand. */
    public void setManual(Lyrics.Result r) { setResult(r); }

    private void say(String s, long ms) { message = s; msgUntil = SystemClock.uptimeMillis() + ms; }

    private double position() {
        if (ctl == null) return -1;
        PlaybackState s = ctl.getPlaybackState();
        if (s == null) return -1;
        double pos = s.getPosition();
        if (s.getState() == PlaybackState.STATE_PLAYING) {
            pos += (SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime()) * s.getPlaybackSpeed();
        }
        return pos / 1000.0;
    }

    private boolean active() {
        if (ctl == null) return false;
        PlaybackState s = ctl.getPlaybackState();
        if (s == null) return false;
        int st = s.getState();
        return st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_PAUSED || st == PlaybackState.STATE_BUFFERING;
    }

    /* ---------------- Drawing ---------------- */

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            try { update(); } catch (Exception ignored) { }
            h.postDelayed(this, 200);
        }
    };

    private void update() {
        if (ctl == null && (++slow % 15 == 0)) refreshSessions(); // retry every ~3 s
        long now = SystemClock.uptimeMillis();
        if (control && now - lastKey > 10000) setControl(false);

        String c = "", n = "";
        boolean msg = now < msgUntil && !message.isEmpty();
        boolean timed = res != null && res.synced;
        if (timed) {
            double t = position() - delay;
            List<Lyrics.Line> L = res.lines;
            int i = -1;
            while (i + 1 < L.size() && L.get(i + 1).t <= t) i++;
            c = i >= 0 ? (L.get(i).text.isEmpty() ? "♪" : L.get(i).text) : "♪";
            n = i + 1 < L.size() ? L.get(i + 1).text : "";
        }
        if (msg) { c = message; n = nowTitle; }
        if (control && !msg && !timed) { c = res == null ? "No lyrics for this video" : "Lyrics without timing"; n = ""; }

        if (!c.contentEquals(cur.getText())) cur.setText(c);
        if (!n.contentEquals(nxt.getText())) nxt.setText(n);
        nxt.setVisibility(n.isEmpty() ? View.GONE : View.VISIBLE);
        if (control) {
            hint.setText(String.format(Locale.US,
                    "◀ earlier   ▶ later   ▲ ▼ move   OK %s   BACK done      delay %+.1f s",
                    hidden ? "show" : "hide", delay));
        }
        boolean show = control || (!hidden && active() && (msg || timed));
        int vis = show ? View.VISIBLE : View.GONE;
        if (box.getVisibility() != vis) box.setVisibility(vis);
    }

    private void buildOverlay() {
        float size = p.getFloat("size", 30f);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xB3000000);
        bg.setCornerRadius(dp(18));
        box.setBackground(bg);
        box.setPadding(dp(24), dp(10), dp(24), dp(12));

        int maxW = (int) (getResources().getDisplayMetrics().widthPixels * 0.85);
        cur = tv(size, 0xFFFFE08A, true);
        nxt = tv(size * 0.7f, 0xFFE6E6E6, false);
        hint = tv(15, 0xFFFF8A7A, false);
        cur.setMaxWidth(maxW);
        nxt.setMaxWidth(maxW);
        hint.setVisibility(View.GONE);
        box.addView(cur);
        box.addView(nxt);
        box.addView(hint);

        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.y = p.getInt("y", dp(40));
        box.setVisibility(View.GONE);
        wm.addView(box, lp);
    }

    private TextView tv(float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setShadowLayer(6, 0, 2, 0xFF000000);
        return t;
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    public void applySize() {
        float s = p.getFloat("size", 30f);
        cur.setTextSize(TypedValue.COMPLEX_UNIT_SP, s);
        nxt.setTextSize(TypedValue.COMPLEX_UNIT_SP, s * 0.7f);
    }

    /* ---------------- Remote control ---------------- */

    private void setControl(boolean on) {
        control = on;
        hint.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    private void shift(double d) {
        delay = Math.round((delay + d) * 10) / 10.0;
        if (res != null) p.edit().putFloat("d_" + res.id, (float) delay).apply();
    }

    private void moveBox(int dy) {
        lp.y = Math.max(0, lp.y + dy);
        wm.updateViewLayout(box, lp);
        p.edit().putInt("y", lp.y).apply();
    }

    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        int trig = p.getInt("trigger", KeyEvent.KEYCODE_MENU);
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;

        if (!control) {
            if (k != trig) return false;          // all other keys go to YouTube as normal
            if (!down) { setControl(true); lastKey = SystemClock.uptimeMillis(); }
            return true;
        }

        lastKey = SystemClock.uptimeMillis();
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_LEFT:  if (down) shift(-0.5); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: if (down) shift(0.5);  return true;
            case KeyEvent.KEYCODE_DPAD_UP:    if (down) moveBox(dp(30));  return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:  if (down) moveBox(-dp(30)); return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (down) hidden = !hidden;
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (!down) setControl(false);
                return true;
            default:
                if (k == trig) { if (!down) setControl(false); return true; }
                return false;                     // volume, play/pause… still work
        }
    }
}
