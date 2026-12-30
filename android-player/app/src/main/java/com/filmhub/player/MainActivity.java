package com.filmhub.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * FilmPlayer 主页(适配手机触控与电视遥控器方向键):
 * 1. 浏览自己夸克网盘视频直接多线程播放
 * 2. 粘贴夸克分享链接浏览并多线程播放(优先免转存, 失败自动临时转存+播完清理)
 */
public class MainActivity extends Activity {
    private EditText cookieInput, shareInput, passcodeInput, threadsInput;
    private Button btnMine, btnShare;
    private TextView logView;
    private SharedPreferences sp;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sp = getSharedPreferences("film_player", MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF121212);
        root.setPadding(36, 36, 36, 36);

        TextView header = new TextView(this);
        header.setText("FilmPlayer 0.1 · 夸克多线程播放器");
        header.setTextColor(Color.WHITE);
        header.setTextSize(18);
        header.setPadding(0, 0, 0, 20);
        root.addView(header);

        cookieInput = makeEdit("夸克 Cookie (仅保存在本机)", sp.getString("cookie", ""));
        shareInput = makeEdit("夸克分享链接 https://pan.quark.cn/s/xxxx", sp.getString("share", ""));
        passcodeInput = makeEdit("提取码 (没有可留空)", sp.getString("passcode", ""));
        threadsInput = makeEdit("代理线程数 (推荐 32, 范围 1~128)", sp.getString("threads", "32"));
        threadsInput.setInputType(InputType.TYPE_CLASS_NUMBER);

        btnMine = makeButton("浏览我的夸克网盘并播放");
        btnShare = makeButton("解析分享链接并播放");

        logView = new TextView(this);
        logView.setTextColor(0xFFCCCCCC);
        logView.setTextSize(13);
        logView.setPadding(0, 16, 0, 0);
        logView.setText("就绪。先填 Cookie，再点上方按钮选 4K 视频直接测试多线程播放。");

        root.addView(cookieInput);
        root.addView(shareInput);
        root.addView(passcodeInput);
        root.addView(threadsInput);
        root.addView(btnMine);
        root.addView(btnShare);

        ScrollView sv = new ScrollView(this);
        sv.addView(logView);
        root.addView(sv, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);

        btnMine.setOnClickListener(v -> startBrowseMine());
        btnShare.setOnClickListener(v -> startBrowseShare());
    }

    private EditText makeEdit(String hint, String value) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(0xFF888888);
        e.setTextColor(Color.WHITE);
        e.setText(value);
        e.setSingleLine(true);
        return e;
    }

    private Button makeButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setFocusable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = 14;
        b.setLayoutParams(lp);
        return b;
    }

    private void savePrefs() {
        sp.edit()
                .putString("cookie", cookieInput.getText().toString().trim())
                .putString("share", shareInput.getText().toString().trim())
                .putString("passcode", passcodeInput.getText().toString().trim())
                .putString("threads", threadsInput.getText().toString().trim())
                .apply();
    }

    private int getThreads() {
        try {
            return Math.min(128, Math.max(1, Integer.parseInt(threadsInput.getText().toString().trim())));
        } catch (Exception e) {
            return 32;
        }
    }

    private void setLog(String msg) {
        runOnUiThread(() -> logView.setText(msg));
    }

    private void setBusy(boolean busy) {
        runOnUiThread(() -> {
            btnMine.setEnabled(!busy);
            btnShare.setEnabled(!busy);
        });
    }

    // ---------- 浏览自己网盘 ----------
    private void startBrowseMine() {
        savePrefs();
        String ck = cookieInput.getText().toString().trim();
        if (ck.isEmpty()) {
            setLog("请先填入夸克 Cookie");
            return;
        }
        QuarkClient q = new QuarkClient(ck);
        browseMineDir(q, "0", "我的夸克网盘");
    }

    private void browseMineDir(QuarkClient q, String dirFid, String title) {
        setBusy(true);
        setLog("正在加载目录: " + title + " ...");
        new Thread(() -> {
            try {
                List<QuarkClient.Item> items = q.listMine(dirFid);
                runOnUiThread(() -> {
                    setBusy(false);
                    if (items.isEmpty()) {
                        setLog("该目录下没有视频或文件夹");
                        return;
                    }
                    showItemPicker(title, items, it -> {
                        if (it.dir) {
                            browseMineDir(q, it.fid, it.name);
                        } else {
                            resolveAndPlayOwn(q, it);
                        }
                    });
                });
            } catch (Exception e) {
                setBusy(false);
                setLog("加载失败: " + e.getMessage());
            }
        }).start();
    }

    private void resolveAndPlayOwn(QuarkClient q, QuarkClient.Item it) {
        setBusy(true);
        setLog("正在获取直链: " + it.name + " ...");
        new Thread(() -> {
            try {
                QuarkClient.PlayTarget pt = q.resolveOwnFile(it);
                runOnUiThread(() -> {
                    setBusy(false);
                    setLog("已启动播放: " + pt.name);
                    launchPlayer(pt);
                });
            } catch (Exception e) {
                setBusy(false);
                setLog("取链失败: " + e.getMessage());
            }
        }).start();
    }

    // ---------- 浏览分享链接 ----------
    private void startBrowseShare() {
        savePrefs();
        String ck = cookieInput.getText().toString().trim();
        String sh = shareInput.getText().toString().trim();
        String pass = passcodeInput.getText().toString().trim();
        if (ck.isEmpty() || sh.isEmpty()) {
            setLog("请先填入夸克 Cookie 和分享链接");
            return;
        }
        setBusy(true);
        setLog("正在解析分享链接...");
        QuarkClient q = new QuarkClient(ck);
        new Thread(() -> {
            try {
                String[] tk = q.shareToken(sh, pass);
                browseShareDir(q, tk[0], tk[1], "0", "分享内容");
            } catch (Exception e) {
                setBusy(false);
                setLog("解析分享失败: " + e.getMessage());
            }
        }).start();
    }

    private void browseShareDir(QuarkClient q, String pwd, String stoken, String dirFid, String title) {
        setBusy(true);
        setLog("正在加载分享目录: " + title + " ...");
        new Thread(() -> {
            try {
                List<QuarkClient.Item> items = q.listShare(pwd, stoken, dirFid);
                runOnUiThread(() -> {
                    setBusy(false);
                    if (items.isEmpty()) {
                        setLog("分享目录下没有视频或文件夹");
                        return;
                    }
                    showItemPicker(title, items, it -> {
                        if (it.dir) {
                            browseShareDir(q, pwd, stoken, it.fid, it.name);
                        } else {
                            resolveAndPlayShare(q, pwd, stoken, it);
                        }
                    });
                });
            } catch (Exception e) {
                setBusy(false);
                setLog("加载分享失败: " + e.getMessage());
            }
        }).start();
    }

    private void resolveAndPlayShare(QuarkClient q, String pwd, String stoken, QuarkClient.Item it) {
        setBusy(true);
        setLog("正在获取分享直链(优先免转存): " + it.name + " ...");
        new Thread(() -> {
            try {
                QuarkClient.PlayTarget pt = q.resolveShareFile(pwd, stoken, it);
                runOnUiThread(() -> {
                    setBusy(false);
                    setLog("已启动播放(" + (pt.viaNoSave ? "免转存" : "临时转存") + "): " + pt.name);
                    launchPlayer(pt);
                });
            } catch (Exception e) {
                setBusy(false);
                setLog("取链失败: " + e.getMessage());
            }
        }).start();
    }

    private interface ItemClick {
        void onClick(QuarkClient.Item item);
    }

    private void showItemPicker(String title, List<QuarkClient.Item> items, ItemClick listener) {
        List<String> labels = new ArrayList<>();
        for (QuarkClient.Item it : items) {
            if (it.dir) {
                labels.add("[文件夹] " + it.name);
            } else {
                labels.add(it.name + "  (" + (it.size / 1048576) + " MB)");
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(labels.toArray(new String[0]), (d, i) -> listener.onClick(items.get(i)))
                .show();
    }

    private void launchPlayer(QuarkClient.PlayTarget pt) {
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra("url", pt.url);
        intent.putExtra("cookie", pt.cookie);
        intent.putExtra("size", pt.size);
        intent.putExtra("title", pt.name);
        intent.putExtra("threads", getThreads());
        intent.putExtra("cleanupFid", pt.cleanupFid);
        intent.putExtra("viaNoSave", pt.viaNoSave);
        startActivity(intent);
    }
}
