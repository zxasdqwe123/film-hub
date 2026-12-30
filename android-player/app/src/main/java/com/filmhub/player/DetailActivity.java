package com.filmhub.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;

import java.util.ArrayList;
import java.util.List;

/**
 * 影片详情与选集页:
 * - 展示海报、元数据、简介、播放线路切换、分集网格
 * - 若集数链接是夸克分享链接, 自动调用本机 QuarkClient 免转存/临时转存并通过多线程代理播放
 * - 若是普通 m3u8/mp4 直链, 直接交给 ExoPlayer 播放
 */
public class DetailActivity extends Activity {
    private String siteApi, vodId;
    private SourceClient.Vod vod;
    private List<SourceClient.PlayGroup> groups = new ArrayList<>();
    private int activeGroupIdx = 0;

    private ImageView posterView;
    private TextView titleView, metaView, descView, statusView;
    private LinearLayout sourceTabs, episodesContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        siteApi = getIntent().getStringExtra("siteApi");
        vodId = getIntent().getStringExtra("vodId");
        String initName = getIntent().getStringExtra("name");
        String initPic = getIntent().getStringExtra("pic");

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiUtil.BG_DARK);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = UiUtil.dp(this, 16);
        root.setPadding(pad, pad, pad, pad);

        // 顶部返回栏
        TextView backBtn = new TextView(this);
        backBtn.setText("← 返回");
        backBtn.setTextColor(UiUtil.TEXT_PRIMARY);
        backBtn.setTextSize(15);
        backBtn.setPadding(UiUtil.dp(this, 12), UiUtil.dp(this, 6), UiUtil.dp(this, 12), UiUtil.dp(this, 6));
        backBtn.setBackground(UiUtil.focusableCard(this, UiUtil.BG_SURFACE, 8));
        backBtn.setFocusable(true);
        backBtn.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        backLp.bottomMargin = UiUtil.dp(this, 14);
        root.addView(backBtn, backLp);

        // 海报 + 基本信息横向排布
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);

        posterView = new ImageView(this);
        posterView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        posterView.setBackground(UiUtil.roundRect(UiUtil.BG_CARD, UiUtil.dp(this, 10)));
        LinearLayout.LayoutParams posterLp = new LinearLayout.LayoutParams(UiUtil.dp(this, 110), UiUtil.dp(this, 156));
        posterLp.rightMargin = UiUtil.dp(this, 14);
        header.addView(posterView, posterLp);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        titleView = new TextView(this);
        titleView.setText(initName == null ? "加载中..." : initName);
        titleView.setTextColor(UiUtil.TEXT_PRIMARY);
        titleView.setTextSize(19);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);

        metaView = new TextView(this);
        metaView.setTextColor(UiUtil.TEXT_SECONDARY);
        metaView.setTextSize(13);
        metaView.setPadding(0, UiUtil.dp(this, 6), 0, UiUtil.dp(this, 6));

        descView = new TextView(this);
        descView.setTextColor(0xFFD1D5DB);
        descView.setTextSize(13);
        descView.setMaxLines(5);
        descView.setEllipsize(TextUtils.TruncateAt.END);

        info.addView(titleView);
        info.addView(metaView);
        info.addView(descView);
        header.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(header);

        if (initPic != null && !initPic.isEmpty()) {
            Glide.with(this).load(initPic).transform(new RoundedCorners(UiUtil.dp(this, 10))).into(posterView);
        }

        statusView = new TextView(this);
        statusView.setTextColor(UiUtil.ACCENT);
        statusView.setTextSize(13);
        statusView.setPadding(0, UiUtil.dp(this, 12), 0, UiUtil.dp(this, 8));
        statusView.setText("正在获取详情与选集...");
        root.addView(statusView);

        // 线路切换栏
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        sourceTabs = new LinearLayout(this);
        sourceTabs.setOrientation(LinearLayout.HORIZONTAL);
        hsv.addView(sourceTabs);
        root.addView(hsv);

        // 分集列表容器
        episodesContainer = new LinearLayout(this);
        episodesContainer.setOrientation(LinearLayout.VERTICAL);
        episodesContainer.setPadding(0, UiUtil.dp(this, 12), 0, UiUtil.dp(this, 24));
        root.addView(episodesContainer);

        scroll.addView(root);
        setContentView(scroll);

        loadDetail();
    }

    private void loadDetail() {
        new Thread(() -> {
            try {
                SourceClient.Vod v = SourceClient.detail(siteApi, vodId);
                runOnUiThread(() -> bindVod(v));
            } catch (Exception e) {
                runOnUiThread(() -> statusView.setText("加载详情失败: " + e.getMessage()));
            }
        }).start();
    }

    private void bindVod(SourceClient.Vod v) {
        this.vod = v;
        titleView.setText(v.name);
        List<String> meta = new ArrayList<>();
        if (v.year != null && !v.year.isEmpty()) meta.add(v.year);
        if (v.area != null && !v.area.isEmpty()) meta.add(v.area);
        if (v.remarks != null && !v.remarks.isEmpty()) meta.add(v.remarks);
        metaView.setText(TextUtils.join(" · ", meta));
        descView.setText(v.content == null || v.content.isEmpty() ? "暂无简介" : v.content);
        if (v.pic != null && !v.pic.isEmpty()) {
            Glide.with(this).load(v.pic).transform(new RoundedCorners(UiUtil.dp(this, 10))).into(posterView);
        }

        groups = v.parsePlayGroups();
        if (groups.isEmpty()) {
            statusView.setText("该影片暂无可播放线路");
            return;
        }
        statusView.setText("选择线路与集数开始播放：");
        renderSourceTabs();
        renderEpisodes();
    }

    private void renderSourceTabs() {
        sourceTabs.removeAllViews();
        for (int i = 0; i < groups.size(); i++) {
            final int idx = i;
            SourceClient.PlayGroup g = groups.get(i);
            TextView tab = new TextView(this);
            tab.setText(g.from + " (" + g.episodes.size() + ")");
            tab.setTextSize(13);
            tab.setPadding(UiUtil.dp(this, 14), UiUtil.dp(this, 8), UiUtil.dp(this, 14), UiUtil.dp(this, 8));
            boolean active = idx == activeGroupIdx;
            tab.setTextColor(active ? Color.WHITE : UiUtil.TEXT_SECONDARY);
            tab.setBackground(active
                    ? UiUtil.roundRect(UiUtil.ACCENT, UiUtil.dp(this, 18))
                    : UiUtil.focusableCard(this, UiUtil.BG_SURFACE, 18));
            tab.setFocusable(true);
            tab.setOnClickListener(v -> {
                activeGroupIdx = idx;
                renderSourceTabs();
                renderEpisodes();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = UiUtil.dp(this, 10);
            sourceTabs.addView(tab, lp);
        }
    }

    private void renderEpisodes() {
        episodesContainer.removeAllViews();
        if (activeGroupIdx < 0 || activeGroupIdx >= groups.size()) return;
        List<SourceClient.Episode> eps = groups.get(activeGroupIdx).episodes;

        HistoryStore.Entry prev = HistoryStore.find(this, historyKey());
        String lastEp = prev == null ? null : prev.episodeName;

        int cols = 3;
        LinearLayout row = null;
        for (int i = 0; i < eps.size(); i++) {
            if (i % cols == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = UiUtil.dp(this, 10);
                episodesContainer.addView(row, rlp);
            }
            final SourceClient.Episode ep = eps.get(i);
            boolean isLast = ep.name.equals(lastEp);

            TextView btn = new TextView(this);
            btn.setText(ep.name);
            btn.setGravity(Gravity.CENTER);
            btn.setSingleLine(true);
            btn.setEllipsize(TextUtils.TruncateAt.END);
            btn.setTextSize(13);
            btn.setTextColor(isLast ? Color.WHITE : UiUtil.TEXT_PRIMARY);
            btn.setPadding(UiUtil.dp(this, 8), UiUtil.dp(this, 12), UiUtil.dp(this, 8), UiUtil.dp(this, 12));
            btn.setBackground(UiUtil.focusableCard(this, isLast ? UiUtil.ACCENT_DIM : UiUtil.BG_CARD, 8));
            btn.setFocusable(true);
            btn.setOnClickListener(v -> playEpisode(ep));

            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i % cols != cols - 1) blp.rightMargin = UiUtil.dp(this, 8);
            row.addView(btn, blp);
        }
    }

    private String historyKey() {
        return siteApi + "|" + vodId;
    }

    private void playEpisode(SourceClient.Episode ep) {
        if (SourceClient.isQuarkShareUrl(ep.url)) {
            resolveQuarkAndPlay(ep);
            return;
        }
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra("url", ep.url);
        intent.putExtra("title", vod == null ? "" : vod.name);
        intent.putExtra("episodeName", ep.name);
        intent.putExtra("pic", vod == null ? "" : vod.pic);
        intent.putExtra("siteApi", siteApi);
        intent.putExtra("vodId", vodId);
        intent.putExtra("historyId", historyKey());
        intent.putExtra("sourcePlayUrl", ep.url);
        intent.putExtra("useProxy", false);
        startActivity(intent);
    }

    private void resolveQuarkAndPlay(SourceClient.Episode ep) {
        SharedPreferences sp = getSharedPreferences("film_player", MODE_PRIVATE);
        String ck = sp.getString("cookie", "").trim();
        int threads = parseThreads(sp.getString("threads", "32"));
        if (ck.isEmpty()) {
            Toast.makeText(this, "该线路是夸克网盘资源，请先到首页“设置”里填入夸克 Cookie", Toast.LENGTH_LONG).show();
            return;
        }
        statusView.setText("正在本机解析夸克分享: " + ep.name + " ...");
        QuarkClient q = new QuarkClient(ck);
        new Thread(() -> {
            try {
                String[] tk = q.shareToken(ep.url, "");
                List<QuarkClient.Item> items = q.listShare(tk[0], tk[1], "0");
                if (items.isEmpty()) throw new Exception("分享中没有找到视频文件");
                // 如果分享里只有一个视频文件，直接播放；多个则弹窗选择
                if (items.size() == 1 && !items.get(0).dir) {
                    QuarkClient.PlayTarget pt = q.resolveShareFile(tk[0], tk[1], items.get(0));
                    runOnUiThread(() -> launchQuarkPlayer(ep, pt, threads));
                } else {
                    runOnUiThread(() -> pickShareItem(q, tk[0], tk[1], ep, items, threads));
                }
            } catch (Exception e) {
                runOnUiThread(() -> statusView.setText("夸克解析失败: " + e.getMessage()));
            }
        }).start();
    }

    private void pickShareItem(
            QuarkClient q, String pwd, String stoken, SourceClient.Episode ep,
            List<QuarkClient.Item> items, int threads
    ) {
        List<String> names = new ArrayList<>();
        for (QuarkClient.Item it : items) {
            names.add(it.dir ? ("[文件夹] " + it.name) : (it.name + " (" + (it.size / 1048576) + " MB)"));
        }
        new AlertDialog.Builder(this)
                .setTitle("选择夸克视频")
                .setItems(names.toArray(new String[0]), (d, i) -> {
                    QuarkClient.Item chosen = items.get(i);
                    statusView.setText("正在加载: " + chosen.name + " ...");
                    new Thread(() -> {
                        try {
                            if (chosen.dir) {
                                List<QuarkClient.Item> sub = q.listShare(pwd, stoken, chosen.fid);
                                runOnUiThread(() -> pickShareItem(q, pwd, stoken, ep, sub, threads));
                            } else {
                                QuarkClient.PlayTarget pt = q.resolveShareFile(pwd, stoken, chosen);
                                runOnUiThread(() -> launchQuarkPlayer(ep, pt, threads));
                            }
                        } catch (Exception e) {
                            runOnUiThread(() -> statusView.setText("解析失败: " + e.getMessage()));
                        }
                    }).start();
                })
                .show();
    }

    private void launchQuarkPlayer(SourceClient.Episode ep, QuarkClient.PlayTarget pt, int threads) {
        statusView.setText("已启动多线程播放: " + pt.name);
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra("url", pt.url);
        intent.putExtra("cookie", pt.cookie);
        intent.putExtra("size", pt.size);
        intent.putExtra("title", vod == null ? pt.name : vod.name);
        intent.putExtra("episodeName", ep.name);
        intent.putExtra("pic", vod == null ? "" : vod.pic);
        intent.putExtra("siteApi", siteApi);
        intent.putExtra("vodId", vodId);
        intent.putExtra("historyId", historyKey());
        intent.putExtra("sourcePlayUrl", ep.url);
        intent.putExtra("threads", threads);
        intent.putExtra("cleanupFid", pt.cleanupFid);
        intent.putExtra("viaNoSave", pt.viaNoSave);
        intent.putExtra("useProxy", true);
        startActivity(intent);
    }

    private static int parseThreads(String s) {
        try {
            return Math.min(128, Math.max(1, Integer.parseInt(s.trim())));
        } catch (Exception e) {
            return 32;
        }
    }
}
