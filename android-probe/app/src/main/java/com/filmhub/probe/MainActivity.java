package com.filmhub.probe;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.*;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    EditText cookie, share, threads, capMb;
    TextView live, log;
    Button run, mine, del;
    SharedPreferences sp;
    volatile String lastFid;
    volatile Quark lastQ;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences("p", MODE_PRIVATE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 32, 32, 32);
        cookie = edit("夸克 Cookie(只保存在本机)", sp.getString("cookie", ""));
        share = edit("别人的分享链接(用于转存测试)", sp.getString("share", ""));
        threads = edit("多线程数(推荐 32 或 64, 上限 512)", sp.getString("threads", "32"));
        threads.setInputType(InputType.TYPE_CLASS_NUMBER);
        capMb = edit("流量上限 MB(如 200)", sp.getString("cap", "200"));
        capMb.setInputType(InputType.TYPE_CLASS_NUMBER);
        mine = new Button(this); mine.setText("测我自己网盘里的视频(推荐,不转存)");
        run = new Button(this); run.setText("测分享链接(会转存,不能是自己的分享)");
        del = new Button(this); del.setText("删除测试转存的文件"); del.setEnabled(false);
        live = new TextView(this);
        live.setPadding(0, 12, 0, 12);
        live.setText("FilmProbe 0.4 (HTTP/1.1 + 峰值统计) 就绪");
        log = new TextView(this); log.setTextIsSelectable(true);
        root.addView(cookie); root.addView(share); root.addView(threads); root.addView(capMb);
        root.addView(mine); root.addView(run); root.addView(del); root.addView(live);
        ScrollView sv = new ScrollView(this); sv.addView(log);
        root.addView(sv, new ViewGroup.LayoutParams(-1, -1));
        setContentView(root);
        mine.setOnClickListener(v -> pickMine());
        run.setOnClickListener(v -> startShare());
        del.setOnClickListener(v -> new Thread(this::cleanup).start());
    }

    EditText edit(String hint, String val) {
        EditText e = new EditText(this); e.setHint(hint); e.setText(val); e.setSingleLine(true); return e;
    }

    void say(String s) { runOnUiThread(() -> log.append(s + "\n")); }
    void status(String s) { runOnUiThread(() -> live.setText(s)); }

    void save() {
        sp.edit().putString("cookie", cookie.getText().toString()).putString("share", share.getText().toString())
                .putString("threads", threads.getText().toString()).putString("cap", capMb.getText().toString()).apply();
    }

    int nThreads() { return Math.min(512, Math.max(1, Integer.parseInt(threads.getText().toString().trim()))); }
    long capBytes() { return Math.max(10, Long.parseLong(capMb.getText().toString().trim())) * 1048576L; }

    // ---------- 自己网盘: 逐级浏览并选择视频 ----------
    void pickMine() {
        save(); log.setText("");
        final Quark q = new Quark(cookie.getText().toString()); lastQ = q;
        browse(q, "0");
    }

    void browse(Quark q, String dir) {
        new Thread(() -> {
            try {
                final List<Quark.Item> items = q.listMine(dir);
                runOnUiThread(() -> {
                    List<String> names = new ArrayList<>();
                    for (Quark.Item it : items) names.add((it.dir ? "[文件夹] " : "") + it.name + (it.dir ? "" : "  (" + it.size / 1048576 + "MB)"));
                    if (items.isEmpty()) { say("该目录下没有视频或文件夹"); return; }
                    new AlertDialog.Builder(this).setTitle("选择视频/文件夹")
                            .setItems(names.toArray(new String[0]), (d, i) -> {
                                Quark.Item it = items.get(i);
                                if (it.dir) browse(q, it.fid); else benchOne(q, it);
                            }).show();
                });
            } catch (Exception e) { say("失败: " + e); }
        }).start();
    }

    void benchOne(Quark q, Quark.Item it) {
        final int n = nThreads(); final long cap = capBytes();
        mine.setEnabled(false); run.setEnabled(false);
        new Thread(() -> {
            try {
                say("选中: " + it.name + " (" + it.size / 1048576 + " MB)");
                say("获取下载直链...");
                String url = q.downloadUrl(it.fid);
                measure(q, url, it.size, n, cap);
            } catch (Exception e) { say("失败: " + e); }
            runOnUiThread(() -> { mine.setEnabled(true); run.setEnabled(true); });
        }).start();
    }

    void measure(Quark q, String url, long size, int n, long cap) throws Exception {
        long cap1 = Math.max(10 * 1048576L, cap / 4);
        say("1) 单线程测速(最多 10 秒 / " + cap1 / 1048576 + "MB, 分片 16MB)...");
        Bench.Result r1 = Bench.run(url, q.cookie, size, 1, 10, 16, cap1,
                (inst, peak, mb, sec) -> status(String.format("单线程 %.1fs | 实时 %.1f MB/s | 峰值 %.1f MB/s | 已下 %.0f MB", sec, inst, peak, mb)));
        say(String.format("   单线程: 均值 %.1f MB/s (%.0f Mbps) | 峰值 %.1f MB/s | %s | %.1fMB/%.1fs | 错 %d",
                r1.avgMBs, r1.avgMBs * 8, r1.peakMBs, r1.protocol, r1.totalMB, r1.elapsedSec, r1.errors));

        say("2) " + n + " 线程测速(最多 12 秒 / " + cap / 1048576 + "MB, 分片 16MB)...");
        Bench.Result rn = Bench.run(url, q.cookie, size, n, 12, 16, cap,
                (inst, peak, mb, sec) -> status(String.format("%d线程 %.1fs | 实时 %.1f MB/s | 峰值 %.1f MB/s | 已下 %.0f MB", n, sec, inst, peak, mb)));
        say(String.format("   %d 线程: 均值 %.1f MB/s (%.0f Mbps) | 峰值 %.1f MB/s | %s | %.1fMB/%.1fs | 错 %d",
                n, rn.avgMBs, rn.avgMBs * 8, rn.peakMBs, rn.protocol, rn.totalMB, rn.elapsedSec, rn.errors));

        status(String.format("完成 | 单线程 %.1f → %d线程 均值 %.1f / 峰值 %.1f MB/s", r1.avgMBs, n, rn.avgMBs, rn.peakMBs));
        say(String.format("\n结论: 均值提速 %.1f 倍, 峰值 %.1f MB/s (%.0f Mbps)。高码率4K动漫一般需 >12 MB/s。",
                rn.avgMBs / Math.max(0.01, r1.avgMBs), rn.peakMBs, rn.peakMBs * 8));
    }

    // ---------- 别人的分享: 转存后测速 ----------
    void startShare() {
        save(); run.setEnabled(false); mine.setEnabled(false); log.setText("");
        final String ck = cookie.getText().toString(), sh = share.getText().toString();
        final int n = nThreads(); final long cap = capBytes();
        new Thread(() -> {
            try {
                Quark q = new Quark(ck); lastQ = q;
                say("1/4 解析分享链接...");
                String[] t = q.shareToken(sh);
                Quark.Item it = q.pickLargestVideo(t[0], t[1], "0", 2);
                if (it == null) throw new Exception("没找到视频文件");
                say("选中: " + it.name + " (" + it.size / 1048576 + " MB)");
                say("2/4 转存到你的网盘根目录...");
                String fid = q.save(t[0], t[1], it); lastFid = fid;
                runOnUiThread(() -> del.setEnabled(true));
                say("3/4 获取下载直链...");
                String url = q.downloadUrl(fid);
                say("4/4 测速");
                measure(q, url, it.size, n, cap);
                say("可点“删除测试转存的文件”清理。");
            } catch (Exception e) { say("失败: " + e); }
            runOnUiThread(() -> { run.setEnabled(true); mine.setEnabled(true); });
        }).start();
    }

    void cleanup() {
        try { if (lastQ != null && lastFid != null) { lastQ.delete(lastFid); say("已删除测试文件(进入夸克回收站)"); lastFid = null; runOnUiThread(() -> del.setEnabled(false)); } }
        catch (Exception e) { say("删除失败: " + e); }
    }
}
