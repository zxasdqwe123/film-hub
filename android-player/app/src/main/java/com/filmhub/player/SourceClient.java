package com.filmhub.player;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * TVBox 配置订阅与 MacCMS (type=1 JSON) 接口客户端。
 * 兼容:
 * 1. TVBox 标准 config.json (自动提取 type=1 的站点)
 * 2. 直接填入 MacCMS /api.php/provide/vod 接口地址
 */
public class SourceClient {
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .build();

    public static class Site {
        public String key;
        public String name;
        public String api;
        public int type;
    }

    public static class Category {
        public int id;
        public String name;
        public Category(int id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    public static class Episode {
        public String name;
        public String url;
        public Episode(String name, String url) {
            this.name = name;
            this.url = url;
        }
    }

    public static class PlayGroup {
        public String from;
        public List<Episode> episodes = new ArrayList<>();
    }

    public static class Vod {
        public String id;
        public String name;
        public int typeId;
        public String pic;
        public String year;
        public String area;
        public String remarks;
        public String content;
        public String playFrom;
        public String playUrl;

        public List<PlayGroup> parsePlayGroups() {
            List<PlayGroup> out = new ArrayList<>();
            if (playUrl == null || playUrl.trim().isEmpty()) return out;
            String[] froms = (playFrom == null || playFrom.isEmpty())
                    ? new String[]{"默认线路"}
                    : playFrom.split("\\$\\$\\$");
            String[] urls = playUrl.split("\\$\\$\\$");
            for (int i = 0; i < urls.length; i++) {
                PlayGroup g = new PlayGroup();
                g.from = i < froms.length && !froms[i].trim().isEmpty() ? froms[i].trim() : ("线路" + (i + 1));
                String[] eps = urls[i].split("#");
                for (int j = 0; j < eps.length; j++) {
                    String raw = eps[j].trim();
                    if (raw.isEmpty()) continue;
                    int idx = raw.indexOf('$');
                    if (idx > 0) {
                        g.episodes.add(new Episode(raw.substring(0, idx).trim(), raw.substring(idx + 1).trim()));
                    } else {
                        g.episodes.add(new Episode("第" + (j + 1) + "集", raw));
                    }
                }
                if (!g.episodes.isEmpty()) out.add(g);
            }
            return out;
        }
    }

    public static class PageResult {
        public List<Category> categories = new ArrayList<>();
        public List<Vod> list = new ArrayList<>();
        public int page = 1;
        public int pageCount = 1;
        public int total = 0;
    }

    private static String fetchText(String url) throws Exception {
        Request req = new Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) FilmHub/0.2")
                .build();
        try (Response resp = HTTP.newCall(req).execute()) {
            if (!resp.isSuccessful() || resp.body() == null) {
                throw new Exception("HTTP " + resp.code() + " (" + url + ")");
            }
            return resp.body().string();
        }
    }

    /** 去掉 TVBox 配置里常见的 // 注释行再解析 JSON */
    private static String stripJsonComments(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (String line : raw.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("//")) continue;
            sb.append(line).append('\n');
        }
        return sb.toString().trim();
    }

    /** 加载 TVBox config.json 或直接作为单个 MacCMS 接口 */
    public static List<Site> loadSites(String configUrl) throws Exception {
        String url = configUrl == null ? "" : configUrl.trim();
        if (url.isEmpty()) throw new Exception("源地址不能为空");

        String body = stripJsonComments(fetchText(url));
        JSONObject root = new JSONObject(body);
        List<Site> sites = new ArrayList<>();

        if (root.has("sites")) {
            JSONArray arr = root.getJSONArray("sites");
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                int type = o.optInt("type", -1);
                String api = o.optString("api", "").trim();
                if (type == 1 && (api.startsWith("http://") || api.startsWith("https://"))) {
                    Site s = new Site();
                    s.key = o.optString("key", "site-" + i);
                    s.name = o.optString("name", s.key);
                    s.api = api;
                    s.type = type;
                    sites.add(s);
                }
            }
            if (sites.isEmpty()) {
                throw new Exception("配置中未找到标准 JSON 源 (type=1)；暂不支持 jar/js 加密爬虫源");
            }
            return sites;
        }

        // 如果直接返回了 MacCMS 的 list/class 字段，则把该地址当成一个独立站点
        if (root.has("list") || root.has("class")) {
            Site s = new Site();
            s.key = "direct";
            s.name = "自定义源";
            s.api = url;
            s.type = 1;
            sites.add(s);
            return sites;
        }

        throw new Exception("无法识别的配置格式");
    }

    public static PageResult list(String apiBase, Integer typeId, String keyword, int page) throws Exception {
        StringBuilder u = new StringBuilder(apiBase);
        u.append(apiBase.contains("?") ? "&" : "?");
        u.append("ac=detail&pg=").append(Math.max(1, page));
        if (typeId != null && typeId > 0) {
            u.append("&t=").append(typeId);
        }
        if (keyword != null && !keyword.trim().isEmpty()) {
            u.append("&wd=").append(URLEncoder.encode(keyword.trim(), "UTF-8"));
        }
        return parsePage(new JSONObject(fetchText(u.toString())));
    }

    public static Vod detail(String apiBase, String vodId) throws Exception {
        String sep = apiBase.contains("?") ? "&" : "?";
        String u = apiBase + sep + "ac=detail&ids=" + URLEncoder.encode(vodId, "UTF-8");
        PageResult pr = parsePage(new JSONObject(fetchText(u)));
        if (pr.list.isEmpty()) throw new Exception("未找到影片详情");
        return pr.list.get(0);
    }

    private static PageResult parsePage(JSONObject o) {
        PageResult r = new PageResult();
        r.page = o.optInt("page", 1);
        r.pageCount = Math.max(1, o.optInt("pagecount", 1));
        r.total = o.optInt("total", 0);

        JSONArray cls = o.optJSONArray("class");
        if (cls != null) {
            for (int i = 0; i < cls.length(); i++) {
                JSONObject c = cls.optJSONObject(i);
                if (c != null) {
                    r.categories.add(new Category(c.optInt("type_id"), c.optString("type_name")));
                }
            }
        }

        JSONArray arr = o.optJSONArray("list");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                Vod v = new Vod();
                v.id = String.valueOf(item.opt("vod_id"));
                v.name = item.optString("vod_name", "");
                v.typeId = item.optInt("type_id", 0);
                v.pic = item.optString("vod_pic", "");
                v.year = item.optString("vod_year", "");
                v.area = item.optString("vod_area", "");
                v.remarks = item.optString("vod_remarks", "");
                v.content = cleanHtml(item.optString("vod_content", ""));
                v.playFrom = item.optString("vod_play_from", "");
                v.playUrl = item.optString("vod_play_url", "");
                r.list.add(v);
            }
        }
        return r;
    }

    private static String cleanHtml(String s) {
        if (s == null) return "";
        return s.replaceAll("<[^>]+>", "").replace("&nbsp;", " ").trim();
    }

    public static boolean isQuarkShareUrl(String url) {
        return url != null && url.contains("pan.quark.cn/s/");
    }
}
