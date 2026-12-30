package com.filmhub.player;

import android.app.Activity;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;

/**
 * 全屏 ExoPlayer 播放页:
 * - 启动本机 MultiThreadProxy(HTTP/1.1), 把 127.0.0.1 流喂给 Media3 ExoPlayer
 * - 左上角实时悬浮显示代理速度/线程/缓冲, 方便直观验证高码率 4K 动漫效果
 * - 退出时自动关闭代理并清理临时转存文件(如有)
 */
public class PlayerActivity extends Activity {
    private PlayerView playerView;
    private TextView hud;
    private ExoPlayer player;
    private MultiThreadProxy proxy;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String title;
    private String cleanupFid;
    private String cookie;
    private boolean viaNoSave;
    private volatile boolean released = false;

    private final Runnable hudTick = new Runnable() {
        @Override
        public void run() {
            if (released) return;
            updateHud();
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
        final int threads = getIntent().getIntExtra("threads", 32);
        cleanupFid = getIntent().getStringExtra("cleanupFid");
        viaNoSave = getIntent().getBooleanExtra("viaNoSave", false);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        playerView = new PlayerView(this);
        playerView.setKeepScreenOn(true);
        playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
        root.addView(playerView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        hud = new TextView(this);
        hud.setTextColor(Color.WHITE);
        hud.setTextSize(12);
        hud.setBackgroundColor(0x88000000);
        hud.setPadding(18, 10, 18, 10);
        hud.setText("正在启动本机多线程代理...");
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.setMargins(20, 20, 20, 20);
        root.addView(hud, lp);

        setContentView(root);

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
    }

    private void startPlayer(String localUrl) {
        if (released) return;
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                        15_000, // minBufferMs
                        60_000, // maxBufferMs: 多攒缓冲扛高码率打斗峰值
                        1_500,  // bufferForPlaybackMs: 快速起播
                        3_000   // bufferForPlaybackAfterRebufferMs
                )
                .build();

        player = new ExoPlayer.Builder(this)
                .setLoadControl(loadControl)
                .build();
        playerView.setPlayer(player);

        player.addListener(new Player.Listener() {
            @Override
            public void onPlayerError(PlaybackException error) {
                hud.setText("播放出错: " + error.getErrorCodeName() + " - " + error.getMessage());
            }
        });

        MediaItem item = MediaItem.fromUri(Uri.parse(localUrl));
        player.setMediaItem(item);
        player.prepare();
        player.play();
        handler.post(hudTick);
    }

    private void updateHud() {
        MultiThreadProxy p = proxy;
        ExoPlayer pl = player;
        if (p == null || pl == null) return;
        MultiThreadProxy.Stats s = p.sampleStats();
        long bufAheadSec = Math.max(0, (pl.getBufferedPosition() - pl.getCurrentPosition()) / 1000);
        String state;
        switch (pl.getPlaybackState()) {
            case Player.STATE_BUFFERING: state = "缓冲中"; break;
            case Player.STATE_READY: state = pl.isPlaying() ? "播放中" : "已暂停"; break;
            case Player.STATE_ENDED: state = "播放完毕"; break;
            default: state = "加载中"; break;
        }
        String mode = viaNoSave ? "免转存" : (cleanupFid != null ? "临时转存" : "网盘直连");
        hud.setText(String.format(
                "%s [%s | %s]\n代理 %.1f MB/s | 线程 %d/%d | 代理缓冲 %.1f MB | 播放器缓冲 %ds | 错 %d",
                title == null ? "" : title, state, mode,
                s.speedMBs, s.activeWorkers, s.configuredThreads, s.bufferedMB, bufAheadSec, s.errors
        ));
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
    protected void onStop() {
        super.onStop();
        if (player != null) player.pause();
    }

    @Override
    protected void onDestroy() {
        released = true;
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
