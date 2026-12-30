package com.filmhub.probe;

import java.io.InputStream;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.Call;
import okhttp3.ConnectionPool;
import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 多线程 Range 下载测速(强制 HTTP/1.1, 与云析一致):
 * - 每个线程持有独立 TCP 连接, 避免 HTTP/2 多路复用挤在单连接里
 * - 实时采样每秒吞吐并记录峰值, 触到时长或流量上限立即停止计时并取消在飞请求, 避免慢连接拖尾拉低均值
 */
public class Bench {
    public static class Result {
        public double avgMBs;
        public double peakMBs;
        public double totalMB;
        public double elapsedSec;
        public String protocol;
        public int errors;
    }

    public interface Progress {
        void onTick(double instantMBs, double peakMBs, double totalMB, double sec);
    }

    public static Result run(
            String url,
            String cookie,
            long fileSize,
            int threads,
            int seconds,
            int chunkMB,
            long maxBytes,
            Progress progress
    ) throws Exception {
        final long chunk = chunkMB * 1024L * 1024L;
        final AtomicLong next = new AtomicLong(0);
        final AtomicLong bytes = new AtomicLong(0);
        final AtomicBoolean stop = new AtomicBoolean(false);
        final AtomicInteger errors = new AtomicInteger(0);
        final AtomicReference<String> proto = new AtomicReference<>("unknown");

        Dispatcher dispatcher = new Dispatcher();
        dispatcher.setMaxRequests(Math.max(64, threads));
        dispatcher.setMaxRequestsPerHost(Math.max(64, threads));

        final OkHttpClient client = new OkHttpClient.Builder()
                .protocols(Collections.singletonList(Protocol.HTTP_1_1))
                .dispatcher(dispatcher)
                .connectionPool(new ConnectionPool(Math.min(threads, 16), 30, TimeUnit.SECONDS))
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .build();

        final long t0 = System.currentTimeMillis();
        final long deadline = t0 + seconds * 1000L;

        Thread[] workers = new Thread[threads];
        for (int t = 0; t < threads; t++) {
            workers[t] = new Thread(() -> {
                byte[] buf = new byte[64 * 1024];
                while (!stop.get() && System.currentTimeMillis() < deadline && bytes.get() < maxBytes) {
                    long start = next.getAndAdd(chunk);
                    if (start >= fileSize) return;
                    long end = Math.min(start + chunk, fileSize) - 1;
                    Request req = new Request.Builder()
                            .url(url)
                            .header("Cookie", cookie)
                            .header("User-Agent", Quark.UA)
                            .header("Referer", "https://pan.quark.cn")
                            .header("Range", "bytes=" + start + "-" + end)
                            .build();
                    Call call = client.newCall(req);
                    try (Response resp = call.execute()) {
                        if (!resp.isSuccessful()) {
                            errors.incrementAndGet();
                            continue;
                        }
                        proto.compareAndSet("unknown", resp.protocol().toString());
                        ResponseBody body = resp.body();
                        if (body == null) continue;
                        try (InputStream in = body.byteStream()) {
                            int n;
                            while (!stop.get() && (n = in.read(buf)) > 0) {
                                long cur = bytes.addAndGet(n);
                                if (cur >= maxBytes || System.currentTimeMillis() >= deadline) {
                                    stop.set(true);
                                    break;
                                }
                            }
                        }
                    } catch (Exception e) {
                        if (!stop.get()) errors.incrementAndGet();
                    }
                }
            }, "bench-" + t);
            workers[t].start();
        }

        // 每 1 秒采样一次实时速度与峰值, 到达上限或超时立即停止计时
        double peakMBs = 0.0;
        long prevBytes = 0;
        long prevTs = t0;
        while (!stop.get()) {
            long now = System.currentTimeMillis();
            if (now >= deadline || bytes.get() >= maxBytes) {
                stop.set(true);
                break;
            }
            Thread.sleep(Math.min(1000L, Math.max(50L, deadline - now)));
            long sampleTs = System.currentTimeMillis();
            long curBytes = bytes.get();
            double dt = Math.max(0.1, (sampleTs - prevTs) / 1000.0);
            double inst = (curBytes - prevBytes) / 1048576.0 / dt;
            if (inst > peakMBs) peakMBs = inst;
            prevBytes = curBytes;
            prevTs = sampleTs;
            if (progress != null) {
                progress.onTick(inst, peakMBs, curBytes / 1048576.0, (sampleTs - t0) / 1000.0);
            }
            if (curBytes >= maxBytes || sampleTs >= deadline) {
                stop.set(true);
                break;
            }
        }

        // 在停止瞬间锁定有效数据与耗时, 不把线程收尾等待算进均值
        long endTs = System.currentTimeMillis();
        long finalBytes = bytes.get();
        double elapsedSec = Math.max(0.2, (endTs - t0) / 1000.0);
        double avgMBs = finalBytes / 1048576.0 / elapsedSec;
        if (avgMBs > peakMBs) peakMBs = avgMBs;

        // 立刻取消在飞请求并回收连接池
        client.dispatcher().cancelAll();
        for (Thread w : workers) {
            try { w.join(2000); } catch (InterruptedException ignored) {}
        }
        client.connectionPool().evictAll();

        Result r = new Result();
        r.avgMBs = avgMBs;
        r.peakMBs = peakMBs;
        r.totalMB = finalBytes / 1048576.0;
        r.elapsedSec = elapsedSec;
        r.protocol = proto.get();
        r.errors = errors.get();
        return r;
    }
}
