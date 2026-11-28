package com.tvlyrics.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds lyrics on LRCLIB (free lyrics database) from a messy YouTube title. */
public class Lyrics {

    public static class Line {
        public final double t;
        public final String text;
        Line(double t, String text) { this.t = t; this.text = text; }
    }

    public static class Result {
        public long id;
        public String track = "", artist = "", plain = "";
        public double duration;
        public boolean synced;
        public List<Line> lines = new ArrayList<>();
    }

    private static final Pattern BRACKETS = Pattern.compile("[\\(\\[【「].*?[\\)\\]】」]");
    private static final Pattern JUNK = Pattern.compile(
            "(?i)\\b(official\\s*(music\\s*)?(video|audio|clip|lyric\\s*video|visualizer)|clip\\s*officiel|"
          + "video\\s*clip|vid[eé]o\\s*officielle|lyrics?|paroles|4k|hd|hq|exclusive|exclusif)\\b");
    private static final Pattern FEAT = Pattern.compile("(?i)\\s+(ft\\.?|feat\\.?|featuring)\\s+.*$");
    private static final Pattern TS = Pattern.compile("\\[(\\d+):(\\d+(?:[.:]\\d+)?)\\]");

    public static String clean(String s) {
        if (s == null) return "";
        s = BRACKETS.matcher(s).replaceAll(" ");
        int bar = s.indexOf('|');
        if (bar > 0) s = s.substring(0, bar);
        s = JUNK.matcher(s).replaceAll(" ");
        s = s.replace("\"", "").replace("“", "").replace("”", "");
        s = s.replaceAll("\\s+", " ").trim();
        s = s.replaceAll("^[-–—\\s]+|[-–—\\s]+$", "");
        return s;
    }

    static String cleanChannel(String c) {
        if (c == null) return "";
        return c.replaceAll("(?i)vevo|\\s*-\\s*topic|official", " ").replaceAll("\\s+", " ").trim();
    }

    /** Main entry: YouTube title + channel + duration (seconds) -> best lyrics, or null. */
    public static Result find(String title, String channel, double dur) throws Exception {
        String c = clean(title);
        if (c.isEmpty()) return null;
        String artist = null, track = c;
        String[] parts = c.split("\\s+[-–—]\\s+", 2);
        if (parts.length == 2) {
            artist = parts[0].trim();
            track = FEAT.matcher(parts[1]).replaceAll("").trim();
        }
        Result r = null;
        if (artist != null) r = best(search("track_name=" + enc(track) + "&artist_name=" + enc(artist)), dur, 60);
        if (r == null) r = best(search("q=" + enc(artist != null ? artist + " " + track : c)), dur, 60);
        if (r == null && artist == null) {
            String ch = cleanChannel(channel);
            if (!ch.isEmpty()) r = best(search("q=" + enc(ch + " " + c)), dur, 60);
        }
        // Last try: song name only, but only accept a close duration to avoid wrong songs.
        if (r == null && artist != null) r = best(search("q=" + enc(track)), dur, 8);
        return r;
    }

    public static List<Result> search(String query) throws Exception {
        JSONArray a = new JSONArray(get("https://lrclib.net/api/search?" + query));
        List<Result> out = new ArrayList<>();
        for (int i = 0; i < a.length() && i < 20; i++) {
            JSONObject o = a.getJSONObject(i);
            if (o.optBoolean("instrumental")) continue;
            Result r = from(o);
            if (!r.lines.isEmpty() || !r.plain.isEmpty()) out.add(r);
        }
        return out;
    }

    static Result best(List<Result> list, double dur, double maxDiff) {
        Result b = null;
        double bs = 1e9;
        for (Result r : list) {
            double diff = (dur > 0 && r.duration > 0) ? Math.abs(r.duration - dur) : 0;
            if (diff > maxDiff) continue;
            double score = (r.synced ? 0 : 40) + diff;
            if (score < bs) { bs = score; b = r; }
        }
        return b;
    }

    static Result from(JSONObject o) {
        Result r = new Result();
        r.id = o.optLong("id");
        r.track = o.optString("trackName", "");
        r.artist = o.optString("artistName", "");
        r.duration = o.optDouble("duration", 0);
        String synced = o.isNull("syncedLyrics") ? "" : o.optString("syncedLyrics", "");
        r.plain = o.isNull("plainLyrics") ? "" : o.optString("plainLyrics", "");
        r.lines = parse(synced);
        r.synced = !r.lines.isEmpty();
        return r;
    }

    static List<Line> parse(String lrc) {
        List<Line> out = new ArrayList<>();
        if (lrc == null) return out;
        for (String raw : lrc.split("\n")) {
            Matcher m = TS.matcher(raw);
            String text = raw.replaceAll("\\[[^\\]]*\\]", "").trim();
            while (m.find()) {
                double t = Integer.parseInt(m.group(1)) * 60 + Double.parseDouble(m.group(2).replace(':', '.'));
                out.add(new Line(t, text));
            }
        }
        Collections.sort(out, (x, y) -> Double.compare(x.t, y.t));
        return out;
    }

    public static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(12000);
        c.setRequestProperty("User-Agent", "TVLyrics/1.0 (Android TV app)");
        try {
            if (c.getResponseCode() != 200) return "[]";
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append('\n');
            }
            return sb.toString();
        } finally {
            c.disconnect();
        }
    }
}
