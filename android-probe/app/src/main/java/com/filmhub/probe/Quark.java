package com.filmhub.probe;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 夸克网盘接口(只在本机、用你自己的 cookie 调用)。 */
public class Quark {
    public static final String UA = "quark-cloud-drive/2.5.20 Chrome/100.0.4896.160 Electron/18.3.5.12-a038f7b798 Safari/537.36 Channel/pckk_other_ch";
    static final String BASE = "https://drive-pc.quark.cn/1/clouddrive";

    public String cookie;
    public Quark(String cookie) { this.cookie = cookie.trim(); }

    public static class Item {
        public String fid, token, name; public long size; public boolean dir;
    }

    static String pwdId(String url) {
        String s = url.trim();
        int i = s.indexOf("/s/");
        if (i >= 0) s = s.substring(i + 3);
        int e = 0;
        while (e < s.length() && (Character.isLetterOrDigit(s.charAt(e)))) e++;
        return s.substring(0, e);
    }

    String call(String method, String path, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(15000); c.setReadTimeout(30000);
        c.setRequestProperty("Cookie", cookie);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Referer", "https://pan.quark.cn");
        c.setRequestProperty("Content-Type", "application/json");
        if (body != null) {
            c.setDoOutput(true);
            try (OutputStream o = c.getOutputStream()) { o.write(body.getBytes("UTF-8")); }
        }
        // 保存服务端下发的 cookie(如 __puus), 下载时需要
        List<String> sc = c.getHeaderFields().get("Set-Cookie");
        if (sc != null) mergeCookies(sc);
        InputStream in = c.getResponseCode() < 400 ? c.getInputStream() : c.getErrorStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toString("UTF-8");
    }

    void mergeCookies(List<String> setCookies) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String p : cookie.split(";")) { int i = p.indexOf('='); if (i > 0) m.put(p.substring(0, i).trim(), p.substring(i + 1).trim()); }
        for (String h : setCookies) {
            String kv = h.split(";")[0]; int i = kv.indexOf('=');
            if (i > 0) m.put(kv.substring(0, i).trim(), kv.substring(i + 1).trim());
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : m.entrySet()) { if (sb.length() > 0) sb.append("; "); sb.append(e.getKey()).append('=').append(e.getValue()); }
        cookie = sb.toString();
    }

    static JSONObject ok(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        if (o.optInt("status", 200) >= 400 || o.optInt("code", 0) != 0)
            throw new Exception("夸克返回错误: " + o.optString("message", json));
        return o;
    }

    public String[] shareToken(String shareUrl) throws Exception {
        String pwd = pwdId(shareUrl);
        JSONObject b = new JSONObject().put("pwd_id", pwd).put("passcode", "");
        JSONObject o = ok(call("POST", "/share/sharepage/token?pr=ucpro&fr=pc", b.toString()));
        return new String[]{pwd, o.getJSONObject("data").getString("stoken")};
    }

    public Item pickLargestVideo(String pwd, String stoken, String dirFid, int depth) throws Exception {
        String q = "/share/sharepage/detail?pr=ucpro&fr=pc&pwd_id=" + pwd + "&stoken=" + URLEncoder.encode(stoken, "UTF-8")
                + "&pdir_fid=" + dirFid + "&force=0&_page=1&_size=100&_fetch_banner=0&_fetch_share=0&_fetch_total=1&_sort=file_type:asc,updated_at:desc";
        JSONArray list = ok(call("GET", q, null)).getJSONObject("data").getJSONArray("list");
        Item best = null;
        for (int i = 0; i < list.length(); i++) {
            JSONObject f = list.getJSONObject(i);
            if (f.optBoolean("dir")) {
                if (depth > 0) { Item s = pickLargestVideo(pwd, stoken, f.getString("fid"), depth - 1); if (s != null && (best == null || s.size > best.size)) best = s; }
            } else if (f.optInt("category") == 1 || f.optString("format_type").startsWith("video")) {
                Item it = new Item(); it.fid = f.getString("fid"); it.token = f.getString("share_fid_token");
                it.name = f.getString("file_name"); it.size = f.optLong("size");
                if (best == null || it.size > best.size) best = it;
            }
        }
        return best;
    }

    /** 转存到网盘根目录, 返回新文件 fid */
    public String save(String pwd, String stoken, Item it) throws Exception {
        JSONObject b = new JSONObject()
                .put("fid_list", new JSONArray().put(it.fid))
                .put("fid_token_list", new JSONArray().put(it.token))
                .put("to_pdir_fid", "0").put("pwd_id", pwd).put("stoken", stoken)
                .put("pdir_fid", "0").put("scene", "link");
        String task = ok(call("POST", "/share/sharepage/save?pr=ucpro&fr=pc", b.toString())).getJSONObject("data").getString("task_id");
        for (int i = 0; i < 40; i++) {
            Thread.sleep(500);
            JSONObject d = ok(call("GET", "/task?pr=ucpro&fr=pc&task_id=" + task + "&retry_index=" + i, null)).getJSONObject("data");
            if (d.optInt("status") == 2) return d.getJSONObject("save_as").getJSONArray("save_as_top_fids").getString(0);
        }
        throw new Exception("转存超时");
    }

    public String downloadUrl(String fid) throws Exception {
        JSONObject b = new JSONObject().put("fids", new JSONArray().put(fid));
        JSONObject o = ok(call("POST", "/file/download?pr=ucpro&fr=pc&sys=win32&ve=3.23.2", b.toString()));
        return o.getJSONArray("data").getJSONObject(0).getString("download_url");
    }

    public void delete(String fid) throws Exception {
        JSONObject b = new JSONObject().put("action_type", 2).put("filelist", new JSONArray().put(fid)).put("exclude_fids", new JSONArray());
        ok(call("POST", "/file/delete?pr=ucpro&fr=pc", b.toString()));
    }

    /** 列出自己网盘某目录下的文件(dir=true 为文件夹) */
    public java.util.List<Item> listMine(String pdirFid) throws Exception {
        String q = "/file/sort?pr=ucpro&fr=pc&pdir_fid=" + pdirFid + "&_page=1&_size=100&_fetch_total=1&_sort=file_type:asc,updated_at:desc";
        JSONArray list = ok(call("GET", q, null)).getJSONObject("data").getJSONArray("list");
        java.util.List<Item> out = new java.util.ArrayList<>();
        for (int i = 0; i < list.length(); i++) {
            JSONObject f = list.getJSONObject(i);
            Item it = new Item(); it.fid = f.getString("fid"); it.name = f.getString("file_name");
            it.size = f.optLong("size"); it.dir = f.optBoolean("dir");
            boolean video = f.optInt("category") == 1 || f.optString("format_type").startsWith("video");
            if (it.dir || video) out.add(it);
        }
        return out;
    }
}
