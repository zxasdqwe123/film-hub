package com.filmhub.player;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;

/**
 * 全屏 Media3 ExoPlayer 播放页:
 * - 夸克视频走本机 HTTP/1.1 MultiThreadProxy; 标准 m3u8/mp4 直链直接播放
 * - 120 秒大缓冲(扛高码率 4K 动漫斗法峰值 & 倍速播放)
 * - 右上角一键切倍速(1.0x / 1.25x / 1.5x / 2.0x / 0.75x) + 显示/隐藏代理速度 HUD
 * - 自动断点续播 + 自动保存观看进度 + 退出自动清理临时转存文件
 */
public class PlayerActivity extends Activity {
    private static final float[] SPEEDS = {1.0f, 1.25f, 1.5f, 2.0f, 0.75f};

    private PlayerView playerView;
    private TextView hud, btnSpeed, btnHudToggle;
    private ExoPlayer player;
    private MultiThreadProxy proxy;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private String title, episodeName, pic, siteApi, vodId, historyId, sourcePlayUrl;
    private String cleanupFid, cookie;
    private boolean viaNoSave, useProxy;
    private int speedIdx = 0;
    private boolean hudVisible = true;
    private int tickCount = 0;
    private volatile boolean released = false;

    private final Runnable hudTick = new Runnable() {
        @Override
        public void run() {
            if (released) return;
            updateHud();
            tickCount++;
            if (tickCount % 10 == 0) saveProgress();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemUi();

        final String url = getIntent().getStringExtra("url");
        cookie = getIntent().getStringExtra("cookie");
        final long size = getIntent().getLongExtra("size", 0);
        title = getIntent().getStringExtra("title");
        episodeName = getIntent().getStringExtra("episodeName");
        pic = getIntent().getStringExtra("pic");
        siteApi = getIntent().getStringExtra("siteApi");
        vodId = getIntent().getStringExtra("vodId");
        historyId = getIntent().getStringExtra("historyId");
        sourcePlayUrl = getIntent().getStringExtra("sourcePlayUrl");
        final int threads = getIntent().getIntExtra("threads", 32);
        cleanupFid = getIntent().getStringExtra("cleanupFid");
        viaNoSave = getIntent().getBooleanExtra("viaNoSave", false);
        useProxy = getIntent().getBooleanExtra("useProxy", size > 0 && cookie != null && !cookie.isEmpty());

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        playerView = new PlayerView(this);
        playerView.setKeepScreenOn(true);
        playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
        root.addView(playerView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // 左上角实时监控 HUD
        hud = new TextView(this);
        hud.setTextColor(Color.WHITE);
        hud.setTextSize(12);
        hud.setBackground(pillBg(0x99000000));
        hud.setPadding(20, 10, 20, 10);
        hud.setText(useProxy ? "正在启动本机多线程代理..." : "正在加载视频流...");
        FrameLayout.LayoutParams hudLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        hudLp.gravity = Gravity.TOP | Gravity.START;
        hudLp.setMargins(20, 20, 20, 20);
        root.addView(hud, hudLp);

        // 右上角快捷控制栏: 倍速 + HUD 开关
        LinearLayout topRight = new LinearLayout(this);
        topRight.setOrientation(LinearLayout.HORIZONTAL);
        btnSpeed = makePillButton("1.0x");
        btnHudToggle = makePillButton("监控");
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        gap.leftMargin = 12;
        topRight.addView(btnSpeed);
        topRight.addView(btnHudToggle, gap);

        FrameLayout.LayoutParams trLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        trLp.gravity = Gravity.TOP | Gravity.END;
        trLp.setMargins(20, 20, 20, 20);
        root.addView(topRight, trLp);

        btnSpeed.setOnClickListener(v -> cycleSpeed());
        btnHudToggle.setOnClickListener(v -> {
            hudVisible = !hudVisible;
            hud.setVisibility(hudVisible ? View.VISIBLE : View.GONE);
            btnHudToggle.setText(hudVisible ? "监控" : "显示");
        });

        setContentView(root);

        if (useProxy) {
            new Thread(() -> {
                try {
                    MultiThreadProxy p = new MultiThreadProxy(url, cookie, size, threads);
                    if (released) {
                        p.close();
                        return;
                    }
                    proxy = p;
                    runOnUiThread(() -> startPlayer(p.getLocalUrl()));
                } catch (Exception e) {
                    runOnUiThread(() -> hud.setText("代理启动失败: " + e.getMessage()));
                }
            }, "proxy-init").start();
        } else {
            startPlayer(url);
        }
    }

    private TextView makePillButton(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(13);
        tv.setPadding(24, 12, 24, 12);
        tv.setBackground(pillBg(0xAA1F2937));
        tv.setFocusable(true);
        return tv;
    }

    private static GradientDrawable pillBg(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(24f);
        return d;
    }

    private void cycleSpeed() {
        speedIdx = (speedIdx + 1) % SPEEDS.length;
        float spd = SPEEDS[speedIdx];
        btnSpeed.setText(spd + "x");
        if (player != null) {
            player.setPlaybackParameters(new PlaybackParameters(spd));
        }
        Toast.makeText(this, "倍速: " + spd + "x", Toast.LENGTH_SHORT).show();
    }

    private void startPlayer(String playUri) {
        if (released || playUri == null) return;
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                        20_000,  // minBufferMs
                        120_000, // maxBufferMs: 120 秒大缓冲, 扛 4K 动漫斗法高码率与 2x 倍速
                        1_500,   // bufferForPlaybackMs: 快速起播
                        3_000    // bufferForPlaybackAfterRebufferMs
                )
                .build();

        player = new ExoPlayer.Builder(this)
                .setLoadControl(loadControl)
                .build();
        playerView.setPlayer(player);

        player.addListener(new Player.Listener() {
            @Override
            public void onPlayerError(PlaybackException error) {
                hud.setVisibility(View.VISIBLE);
                hud.setText("播放出错: " + error.getErrorCodeName() + " - " + error.getMessage());
            }
        });

        MediaItem item = MediaItem.fromUri(Uri.parse(playUri));
        player.setMediaItem(item);

        // 断点续播
        if (historyId != null) {
            HistoryStore.Entry prev = HistoryStore.find(this, historyId);
            if (prev != null && prev.positionMs > 5_000
                    && (prev.durationMs <= 0 || prev.positionMs < prev.durationMs - 15_000)) {
                boolean sameEp = episodeName == null || episodeName.equals(prev.episodeName);
                if (sameEp) {
                    player.seekTo(prev.positionMs);
                    Toast.makeText(this, "已续播到 " + HistoryStore.formatMs(prev.positionMs), Toast.LENGTH_SHORT).show();
                }
            }
        }

        player.prepare();
        player.play();
        handler.post(hudTick);
    }

    private void updateHud() {
        ExoPlayer pl = player;
        if (pl == null) return;
        long bufAheadSec = Math.max(0, (pl.getBufferedPosition() - pl.getCurrentPosition()) / 1000);
        String state;
        switch (pl.getPlaybackState()) {
            case Player.STATE_BUFFERING: state = "缓冲中"; break;
            case Player.STATE_READY: state = pl.isPlaying() ? "播放中" : "已暂停"; break;
            case Player.STATE_ENDED: state = "播放完毕"; break;
            default: state = "加载中"; break;
        }
        String label = (title == null ? "" : title)
                + (episodeName != null && !episodeName.isEmpty() ? " · " + episodeName : "");

        MultiThreadProxy p = proxy;
        if (p != null) {
            MultiThreadProxy.Stats s = p.sampleStats();
            String mode = viaNoSave ? "免转存" : (cleanupFid != null ? "临时转存" : "网盘多线程");
            hud.setText(String.format(
                    "%s [%s | %s | %.2fx]\n代理 %.1f MB/s | 线程 %d/%d | 代理缓冲 %.1f MB | 播放器缓冲 %ds | 错 %d",
                    label, state, mode, SPEEDS[speedIdx],
                    s.speedMBs, s.activeWorkers, s.configuredThreads, s.bufferedMB, bufAheadSec, s.errors
            ));
        } else {
            hud.setText(String.format(
                    "%s [%s | 直连 | %.2fx]\n播放器缓冲 %ds",
                    label, state, SPEEDS[speedIdx], bufAheadSec
            ));
        }
    }

    private void saveProgress() {
        if (player == null || historyId == null || historyId.isEmpty()) return;
        long pos = player.getCurrentPosition();
        long dur = Math.max(0, player.getDuration());
        if (pos <= 0) return;
        HistoryStore.Entry e = new HistoryStore.Entry();
        e.id = historyId;
        e.title = title;
        e.pic = pic;
        e.episodeName = episodeName;
        e.playUrl = sourcePlayUrl;
        e.siteApi = siteApi;
        e.vodId = vodId;
        e.isQuarkDirect = useProxy;
        e.positionMs = pos;
        e.durationMs = dur;
        HistoryStore.save(this, e);
    }

    @SuppressWarnings("deprecation")
    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override
    protected void onPause() {
        saveProgress();
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (player != null) player.pause();
    }

    @Override
    protected void onDestroy() {
        released = true;
        saveProgress();
        handler.removeCallbacks(hudTick);
        if (player != null) {
            player.release();
            player = null;
        }
        if (proxy != null) {
            proxy.close();
            proxy = null;
        }
        if (cleanupFid != null && cookie != null) {
            final String fid = cleanupFid;
            final String ck = cookie;
            new Thread(() -> new QuarkClient(ck).deleteFile(fid), "quark-cleanup").start();
        }
        super.onDestroy();
    }
}
