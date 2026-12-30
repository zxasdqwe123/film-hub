package com.filmhub.player;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 本地观看历史与断点续播记录(最多保存 50 条)。 */
public class HistoryStore {
    private static final String PREF = "film_history";
    private static final String KEY = "items";
    private static final int MAX_ITEMS = 50;

    public static class Entry {
        public String id;          // 唯一键(如 siteApi|vodId 或 quark|fid)
        public String title;
        public String pic;
        public String episodeName;
        public String playUrl;     // 夸克分享链接/直链/m3u8
        public String siteApi;     // 若来自影视源, 可跳回详情页
        public String vodId;
        public boolean isQuarkDirect;
        public long positionMs;
        public long durationMs;
        public long updatedAt;
    }

    public static List<Entry> load(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String raw = sp.getString(KEY, "[]");
        List<Entry> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Entry e = new Entry();
                e.id = o.optString("id");
                e.title = o.optString("title");
                e.pic = o.optString("pic");
                e.episodeName = o.optString("episodeName");
                e.playUrl = o.optString("playUrl");
                e.siteApi = o.optString("siteApi");
                e.vodId = o.optString("vodId");
                e.isQuarkDirect = o.optBoolean("isQuarkDirect");
                e.positionMs = o.optLong("positionMs");
                e.durationMs = o.optLong("durationMs");
                e.updatedAt = o.optLong("updatedAt");
                out.add(e);
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static Entry find(Context ctx, String id) {
        if (id == null || id.isEmpty()) return null;
        for (Entry e : load(ctx)) {
            if (id.equals(e.id)) return e;
        }
        return null;
    }

    public static void save(Context ctx, Entry entry) {
        if (entry == null || entry.id == null || entry.id.isEmpty()) return;
        entry.updatedAt = System.currentTimeMillis();
        List<Entry> list = load(ctx);
        List<Entry> updated = new ArrayList<>();
        updated.add(entry);
        for (Entry old : list) {
            if (!entry.id.equals(old.id)) {
                updated.add(old);
            }
            if (updated.size() >= MAX_ITEMS) break;
        }
        persist(ctx, updated);
    }

    public static void clear(Context ctx) {
        persist(ctx, new ArrayList<>());
    }

    private static void persist(Context ctx, List<Entry> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Entry e : list) {
                JSONObject o = new JSONObject();
                o.put("id", e.id);
                o.put("title", e.title == null ? "" : e.title);
                o.put("pic", e.pic == null ? "" : e.pic);
                o.put("episodeName", e.episodeName == null ? "" : e.episodeName);
                o.put("playUrl", e.playUrl == null ? "" : e.playUrl);
                o.put("siteApi", e.siteApi == null ? "" : e.siteApi);
                o.put("vodId", e.vodId == null ? "" : e.vodId);
                o.put("isQuarkDirect", e.isQuarkDirect);
                o.put("positionMs", e.positionMs);
                o.put("durationMs", e.durationMs);
                o.put("updatedAt", e.updatedAt);
                arr.put(o);
            }
        } catch (Exception ignored) {}
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putString(KEY, arr.toString()).apply();
    }

    public static String formatMs(long ms) {
        if (ms <= 0) return "00:00";
        long sec = ms / 1000;
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        if (h > 0) return String.format("%d:%02d:%02d", h, m, s);
        return String.format("%02d:%02d", m, s);
    }
}
