package com.filmhub.player;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * 夸克网盘客户端(仅在设备本机调用, Cookie 不发往任何第三方服务器)。
 * 支持: 浏览自己网盘、解析分享链接、免转存直链(失败自动回退临时转存并支持播完清理)。
 */
public class QuarkClient {
    public static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "quark-cloud-drive/2.5.20 Chrome/100.0.4896.160 Electron/18.3.5.12-a038f7b798 "
                    + "Safari/537.36 Channel/pckk_other_ch";
    private static final String BASE = "https://drive-pc.quark.cn/1/clouddrive";
    private static final String TEMP_DIR_NAME = "_FilmHubTemp";
    private static final MediaType JSON_TYPE = MediaType.get("application/json; charset=utf-8");

    private final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build();

    public volatile String cookie;

    public QuarkClient(String cookie) {
        this.cookie = cookie == null ? "" : cookie.trim();
    }

    public static class Item {
        public String fid;
        public String shareFidToken;
        public String name;
        public long size;
        public boolean dir;
    }

    public static class PlayTarget {
        public String url;
        public String cookie;
        public long size;
        public String name;
        /** 如果走了临时转存回退, 记录转存后的 fid 以便退出播放时清理; 免转存/自己网盘则为 null */
        public String cleanupFid;
        public boolean viaNoSave;
    }

    public static String parsePwdId(String input) {
        String s = input.trim();
        int idx = s.indexOf("/s/");
        if (idx >= 0) s = s.substring(idx + 3);
        int end = 0;
        while (end < s.length() && Character.isLetterOrDigit(s.charAt(end))) end++;
        return s.substring(0, end);
    }

    private String call(String method, String path, String body) throws Exception {
        Request.Builder rb = new Request.Builder()
                .url(BASE + path)
                .header("Cookie", cookie)
                .header("User-Agent", UA)
                .header("Referer", "https://pan.quark.cn");
        if ("POST".equals(method)) {
            rb.post(RequestBody.create(body == null ? "{}" : body, JSON_TYPE));
        } else {
            rb.get();
        }
        try (Response resp = http.newCall(rb.build()).execute()) {
            List<String> sc = resp.headers("Set-Cookie");
            if (!sc.isEmpty()) mergeCookies(sc);
            return resp.body() == null ? "" : resp.body().string();
        }
    }

    private synchronized void mergeCookies(List<String> setCookies) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String p : cookie.split(";")) {
            int i = p.indexOf('=');
            if (i > 0) m.put(p.substring(0, i).trim(), p.substring(i + 1).trim());
        }
        for (String h : setCookies) {
            String kv = h.split(";")[0];
            int i = kv.indexOf('=');
            if (i > 0) m.put(kv.substring(0, i).trim(), kv.substring(i + 1).trim());
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : m.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        cookie = sb.toString();
    }

    private static JSONObject ok(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        if (o.optInt("status", 200) >= 400 || o.optInt("code", 0) != 0) {
            throw new Exception("夸克返回错误: " + o.optString("message", json));
        }
        return o;
    }

    public List<Item> listMine(String pdirFid) throws Exception {
        String q = "/file/sort?pr=ucpro&fr=pc&pdir_fid=" + pdirFid
                + "&_page=1&_size=100&_fetch_total=1&_sort=file_type:asc,updated_at:desc";
        JSONArray list = ok(call("GET", q, null)).getJSONObject("data").getJSONArray("list");
        return parseItems(list, false);
    }

    public String[] shareToken(String shareUrl, String passcode) throws Exception {
        String pwd = parsePwdId(shareUrl);
        if (pwd.isEmpty()) throw new Exception("无法识别夸克分享链接");
        JSONObject b = new JSONObject()
                .put("pwd_id", pwd)
                .put("passcode", passcode == null ? "" : passcode.trim());
        JSONObject o = ok(call("POST", "/share/sharepage/token?pr=ucpro&fr=pc", b.toString()));
        return new String[]{pwd, o.getJSONObject("data").getString("stoken")};
    }

    public List<Item> listShare(String pwd, String stoken, String pdirFid) throws Exception {
        String q = "/share/sharepage/detail?pr=ucpro&fr=pc&pwd_id=" + pwd
                + "&stoken=" + URLEncoder.encode(stoken, "UTF-8")
                + "&pdir_fid=" + pdirFid
                + "&force=0&_page=1&_size=100&_fetch_banner=0&_fetch_share=0&_fetch_total=1"
                + "&_sort=file_type:asc,updated_at:desc";
        JSONArray list = ok(call("GET", q, null)).getJSONObject("data").getJSONArray("list");
        return parseItems(list, true);
    }

    private static List<Item> parseItems(JSONArray list, boolean isShare) throws Exception {
        List<Item> out = new ArrayList<>();
        for (int i = 0; i < list.length(); i++) {
            JSONObject f = list.getJSONObject(i);
            Item it = new Item();
            it.fid = f.getString("fid");
            it.name = f.getString("file_name");
            it.size = f.optLong("size");
            it.dir = f.optBoolean("dir");
            if (isShare) it.shareFidToken = f.optString("share_fid_token");
            boolean video = f.optInt("category") == 1
                    || f.optString("format_type").startsWith("video")
                    || isVideoName(it.name);
            if (it.dir || video) out.add(it);
        }
        return out;
    }

    private static boolean isVideoName(String name) {
        String lower = name.toLowerCase();
        return lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".ts")
                || lower.endsWith(".m2ts") || lower.endsWith(".mov") || lower.endsWith(".avi")
                || lower.endsWith(".webm") || lower.endsWith(".flv");
    }

    public PlayTarget resolveOwnFile(Item it) throws Exception {
        String url = downloadUrl(it.fid);
        PlayTarget pt = new PlayTarget();
        pt.url = url;
        pt.cookie = this.cookie;
        pt.size = it.size;
        pt.name = it.name;
        return pt;
    }

    /** 优先尝试免转存直接取分享直链, 失败时自动回退到临时目录转存。 */
    public PlayTarget resolveShareFile(String pwd, String stoken, Item it) throws Exception {
        try {
            String url = shareDownloadWithoutSave(pwd, stoken, it);
            PlayTarget pt = new PlayTarget();
            pt.url = url;
            pt.cookie = this.cookie;
            pt.size = it.size;
            pt.name = it.name;
            pt.viaNoSave = true;
            return pt;
        } catch (Exception ignored) {
            // 回退到临时目录转存
        }
        String tempDir = ensureTempDir();
        String savedFid = saveToDir(pwd, stoken, it, tempDir);
        String url = downloadUrl(savedFid);
        PlayTarget pt = new PlayTarget();
        pt.url = url;
        pt.cookie = this.cookie;
        pt.size = it.size;
        pt.name = it.name;
        pt.cleanupFid = savedFid;
        return pt;
    }

    public String downloadUrl(String fid) throws Exception {
        JSONObject b = new JSONObject().put("fids", new JSONArray().put(fid));
        JSONObject o = ok(call("POST", "/file/download?pr=ucpro&fr=pc&sys=win32&ve=3.23.2", b.toString()));
        return o.getJSONArray("data").getJSONObject(0).getString("download_url");
    }

    public String shareDownloadWithoutSave(String pwd, String stoken, Item it) throws Exception {
        JSONObject b = new JSONObject()
                .put("fids", new JSONArray().put(it.fid))
                .put("fids_token", new JSONArray().put(it.shareFidToken))
                .put("pwd_id", pwd)
                .put("stoken", stoken)
                .put("speedup_session", "")
                .put("token", "");
        JSONObject o = ok(call("POST", "/file/download?pr=ucpro&fr=pc&sys=win32&ve=3.23.2", b.toString()));
        return o.getJSONArray("data").getJSONObject(0).getString("download_url");
    }

    private String ensureTempDir() throws Exception {
        String q = "/file/sort?pr=ucpro&fr=pc&pdir_fid=0&_page=1&_size=100&_fetch_total=1";
        JSONArray list = ok(call("GET", q, null)).getJSONObject("data").getJSONArray("list");
        for (int i = 0; i < list.length(); i++) {
            JSONObject f = list.getJSONObject(i);
            if (f.optBoolean("dir") && TEMP_DIR_NAME.equals(f.optString("file_name"))) {
                return f.getString("fid");
            }
        }
        JSONObject b = new JSONObject()
                .put("pdir_fid", "0")
                .put("file_name", TEMP_DIR_NAME)
                .put("dir_path", "")
                .put("dir_init_lock", false);
        JSONObject o = ok(call("POST", "/file?pr=ucpro&fr=pc", b.toString()));
        return o.getJSONObject("data").getString("fid");
    }

    private String saveToDir(String pwd, String stoken, Item it, String toDirFid) throws Exception {
        JSONObject b = new JSONObject()
                .put("fid_list", new JSONArray().put(it.fid))
                .put("fid_token_list", new JSONArray().put(it.shareFidToken))
                .put("to_pdir_fid", toDirFid)
                .put("pwd_id", pwd)
                .put("stoken", stoken)
                .put("pdir_fid", "0")
                .put("scene", "link");
        String task = ok(call("POST", "/share/sharepage/save?pr=ucpro&fr=pc", b.toString()))
                .getJSONObject("data").getString("task_id");
        for (int i = 0; i < 40; i++) {
            Thread.sleep(500);
            JSONObject d = ok(call("GET", "/task?pr=ucpro&fr=pc&task_id=" + task + "&retry_index=" + i, null))
                    .getJSONObject("data");
            if (d.optInt("status") == 2) {
                return d.getJSONObject("save_as").getJSONArray("save_as_top_fids").getString(0);
            }
        }
        throw new Exception("转存超时");
    }

    public void deleteFile(String fid) {
        if (fid == null || fid.isEmpty()) return;
        try {
            JSONObject b = new JSONObject()
                    .put("action_type", 2)
                    .put("filelist", new JSONArray().put(fid))
                    .put("exclude_fids", new JSONArray());
            call("POST", "/file/delete?pr=ucpro&fr=pc", b.toString());
        } catch (Exception ignored) {}
    }
}
