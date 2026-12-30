package com.filmhub.probe;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.*;

public class MainActivity extends Activity {
    EditText cookie, share, threads;
    TextView log;
    Button run, del;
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
        share = edit("夸克分享链接 https://pan.quark.cn/s/xxxx", sp.getString("share", ""));
        threads = edit("多线程数(如 64)", sp.getString("threads", "64"));
        threads.setInputType(InputType.TYPE_CLASS_NUMBER);
        run = new Button(this); run.setText("开始测试(转存最大视频并测速)");
        del = new Button(this); del.setText("删除测试转存的文件"); del.setEnabled(false);
        log = new TextView(this); log.setTextIsSelectable(true);
        root.addView(cookie); root.addView(share); root.addView(threads); root.addView(run); root.addView(del);
        ScrollView sv = new ScrollView(this); sv.addView(log);
        root.addView(sv, new ViewGroup.LayoutParams(-1, -1));
        setContentView(root);
        run.setOnClickListener(v -> start());
        del.setOnClickListener(v -> new Thread(this::cleanup).start());
    }

    EditText edit(String hint, String val) {
        EditText e = new EditText(this); e.setHint(hint); e.setText(val); e.setSingleLine(true); return e;
    }

    void say(String s) { runOnUiThread(() -> log.append(s + "\n")); }

    void start() {
        sp.edit().putString("cookie", cookie.getText().toString()).putString("share", share.getText().toString())
                .putString("threads", threads.getText().toString()).apply();
        run.setEnabled(false); log.setText("");
        final String ck = cookie.getText().toString(), sh = share.getText().toString();
        final int n = Math.max(1, Integer.parseInt(threads.getText().toString().trim()));
        new Thread(() -> {
            try {
                Quark q = new Quark(ck); lastQ = q;
                say("1/5 解析分享链接...");
                String[] t = q.shareToken(sh);
                Quark.Item it = q.pickLargestVideo(t[0], t[1], "0", 2);
                if (it == null) throw new Exception("没找到视频文件");
                say("选中: " + it.name + " (" + it.size / 1048576 + " MB)");
                say("2/5 转存到你的网盘根目录...");
                String fid = q.save(t[0], t[1], it); lastFid = fid;
                runOnUiThread(() -> del.setEnabled(true));
                say("3/5 获取下载直链...");
                String url = q.downloadUrl(fid);
                say("4/5 单线程测速 8 秒...");
                double s1 = Bench.run(url, q.cookie, it.size, 1, 8, 4);
                say(String.format("   单线程: %.1f MB/s (%.0f Mbps)", s1, s1 * 8));
                say("5/5 " + n + " 线程测速 15 秒...");
                double sn = Bench.run(url, q.cookie, it.size, n, 15, 4);
                say(String.format("   %d 线程: %.1f MB/s (%.0f Mbps)", n, sn, sn * 8));
                say(String.format("\n结果: 多线程是单线程的 %.1f 倍。高码率4K一般需要 >12 MB/s(100Mbps)。", sn / Math.max(0.01, s1)));
                say("测试完成。可点上方按钮删除转存的测试文件。");
            } catch (Exception e) { say("失败: " + e); }
            runOnUiThread(() -> run.setEnabled(true));
        }).start();
    }

    void cleanup() {
        try { if (lastQ != null && lastFid != null) { lastQ.delete(lastFid); say("已删除测试文件(进入夸克回收站)"); lastFid = null; runOnUiThread(() -> del.setEnabled(false)); } }
        catch (Exception e) { say("删除失败: " + e); }
    }
}
