package com.tvlyrics.app;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Setup + settings screen. You only open it once; after that just use YouTube. */
public class MainActivity extends Activity {

    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private SharedPreferences p;
    private TextView status, plainView;
    private Button trigBtn;
    private EditText q;
    private LinearLayout results;
    private boolean waitKey;

    private static final String PKG = "com.tvlyrics.app";
    private static final String ADB =
            "One-time setup with ADB (from a PC, or an Android phone app like Bugjaeger):\n\n"
          + "adb connect <TV-IP-address>\n"
          + "adb shell settings put secure enabled_accessibility_services " + PKG + "/" + PKG + ".LyricsService\n"
          + "adb shell settings put secure accessibility_enabled 1\n"
          + "adb shell cmd notification allow_listener " + PKG + "/" + PKG + ".MediaListener";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        p = getSharedPreferences("tvlyrics", MODE_PRIVATE);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFF120D1A);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(48), dp(32), dp(48), dp(48));
        sv.addView(root);

        root.addView(text("TV Lyrics", 34, 0xFFFF6B5A, true));
        root.addView(text("Lyrics on top of the YouTube app. Set it up once, then just watch YouTube.", 18, 0xFFB8AEC4, false));

        status = text("", 20, 0xFFF6F1EA, false);
        status.setPadding(0, dp(16), 0, dp(16));
        root.addView(status);

        LinearLayout row1 = row(root);
        row1.addView(btn("Accessibility settings", v -> open(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        row1.addView(btn("Notification access settings", v -> open("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")));

        TextView adb = text(ADB, 15, 0xFFFFE08A, false);
        adb.setTypeface(Typeface.MONOSPACE);
        adb.setPadding(0, dp(12), 0, dp(20));
        root.addView(adb);

        root.addView(text("Remote control", 24, 0xFFFF6B5A, true));
        root.addView(text("While watching, press the control button, then:  ◀ ▶ fix timing · ▲ ▼ move the box · OK hide/show · BACK done.", 17, 0xFFB8AEC4, false));
        trigBtn = btn("", v -> { waitKey = true; trigBtn.setText("Now press the remote button you want to use…"); });
        root.addView(trigBtn);
        updateTrig();

        LinearLayout row2 = row(root);
        row2.addView(btn("Text smaller", v -> size(-4)));
        row2.addView(btn("Text bigger", v -> size(4)));

        root.addView(spacer());
        root.addView(text("Wrong lyrics? Search by hand", 24, 0xFFFF6B5A, true));
        q = new EditText(this);
        q.setSingleLine(true);
        q.setHint("Artist and song name");
        q.setTextColor(0xFFF6F1EA);
        q.setHintTextColor(0xFF8D8299);
        q.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        q.setOnEditorActionListener((v, id, e) -> { search(); return true; });
        root.addView(q);
        root.addView(btn("Search", v -> search()));
        results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        root.addView(results);
        plainView = text("", 20, 0xFFF6F1EA, false);
        root.addView(plainView);

        setContentView(sv);
        h.post(refresh);
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        ex.shutdownNow();
        super.onDestroy();
    }

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            boolean acc = enabled("enabled_accessibility_services");
            boolean nl = enabled("enabled_notification_listeners");
            LyricsService s = LyricsService.instance;
            String np, ly;
            if (s == null) { np = "—"; ly = "—"; }
            else {
                np = s.ctl == null ? "Nothing yet (start a video in YouTube)" : s.nowTitle + "   [" + s.nowPkg + "]";
                ly = s.res == null ? "—" : s.res.artist + " — " + s.res.track + (s.res.synced ? "  (synced ✓)" : "  (text only)");
            }
            status.setText(String.format(Locale.US,
                    "1. Accessibility service:  %s\n2. Notification access:  %s\n\nNow playing:  %s\nLyrics:  %s",
                    acc ? "ON ✓" : "OFF ✗", nl ? "ON ✓" : "OFF ✗", np, ly));
            h.postDelayed(this, 1000);
        }
    };

    private boolean enabled(String key) {
        String v = Settings.Secure.getString(getContentResolver(), key);
        return v != null && v.contains(getPackageName());
    }

    private void open(String action) {
        try { startActivity(new Intent(action)); }
        catch (Exception e) { toast("Not available on this TV — use the ADB commands below"); }
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (waitKey && code != KeyEvent.KEYCODE_BACK && code != KeyEvent.KEYCODE_DPAD_CENTER
                && code != KeyEvent.KEYCODE_DPAD_UP && code != KeyEvent.KEYCODE_DPAD_DOWN
                && code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT
                && code != KeyEvent.KEYCODE_ENTER && code != KeyEvent.KEYCODE_HOME) {
            p.edit().putInt("trigger", code).apply();
            waitKey = false;
            updateTrig();
            toast("Saved");
            return true;
        }
        return super.onKeyDown(code, e);
    }

    private void updateTrig() {
        int code = p.getInt("trigger", KeyEvent.KEYCODE_MENU);
        trigBtn.setText("Control button: " + KeyEvent.keyCodeToString(code).replace("KEYCODE_", "") + "   (press to change)");
    }

    private void size(int d) {
        float s = Math.max(16f, Math.min(64f, p.getFloat("size", 30f) + d));
        p.edit().putFloat("size", s).apply();
        if (LyricsService.instance != null) LyricsService.instance.applySize();
        toast("Text size " + (int) s);
    }

    private void search() {
        final String text = q.getText().toString().trim();
        if (text.isEmpty()) return;
        results.removeAllViews();
        plainView.setText("");
        results.addView(text("Searching…", 18, 0xFFB8AEC4, false));
        ex.submit(() -> {
            List<Lyrics.Result> list = null;
            try { list = Lyrics.search("q=" + Lyrics.enc(text)); } catch (Exception ignored) { }
            final List<Lyrics.Result> found = list;
            h.post(() -> showResults(found));
        });
    }

    private void showResults(List<Lyrics.Result> list) {
        results.removeAllViews();
        if (list == null || list.isEmpty()) { results.addView(text("Nothing found.", 18, 0xFFB8AEC4, false)); return; }
        for (int i = 0; i < list.size() && i < 10; i++) {
            final Lyrics.Result r = list.get(i);
            int sec = (int) r.duration;
            String label = r.artist + " — " + r.track + "   " + (sec / 60) + ":" + String.format(Locale.US, "%02d", sec % 60)
                    + (r.synced ? "   synced ✓" : "   text only");
            results.addView(btn(label, v -> choose(r)));
        }
        results.getChildAt(0).requestFocus();
    }

    private void choose(Lyrics.Result r) {
        LyricsService s = LyricsService.instance;
        if (s != null) { s.setManual(r); toast("Lyrics set for the video playing now"); }
        else toast("Turn on the accessibility service first");
        plainView.setText(r.synced ? "" : "\n" + r.plain);
    }

    /* ---------- small UI helpers ---------- */

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private Button btn(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(18);
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        parent.addView(r);
        return r;
    }

    private View spacer() {
        View v = new View(this);
        v.setMinimumHeight(dp(24));
        return v;
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
