package com.filmhub.player;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import okhttp3.Call;
import okhttp3.ConnectionPool;
import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 本机 HTTP/1.1 多线程 Range 代理服务器:
 * - 监听 127.0.0.1 随机端口, 给 ExoPlayer 提供标准 HTTP Range 流
 * - 强制 HTTP/1.1(与云析一致), 每个分片走独立 TCP 连接
 * - 首片 512KB 加速起播与拖动, 后续分片 2MB 滑动窗口并发预读, 内存占用严格封顶(~48MB)
 * - 播放器拖动进度条断开旧连接时, 立即取消该会话所有在飞请求, 不浪费带宽
 */
public class MultiThreadProxy {
    private static final int FIRST_CHUNK = 512 * 1024;       // 512KB 首片: 起播/拖动更快出画面
    private static final int NORMAL_CHUNK = 2 * 1024 * 1024; // 2MB 常规分片

    private final String remoteUrl;
    private final String cookie;
    private final long fileSize;
    private final int threads;
    private final int windowChunks;

    private final OkHttpClient client;
    private final ExecutorService connPool = Executors.newCachedThreadPool();
    private final ExecutorService fetchPool;
    private final ServerSocket server;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicInteger sessionSeq = new AtomicInteger(0);

    // 实时监控指标
    private final AtomicLong downloadedBytes = new AtomicLong(0);
    private final AtomicLong bufferedBytes = new AtomicLong(0);
    private final AtomicInteger activeWorkers = new AtomicInteger(0);
    private final AtomicInteger errorCount = new AtomicInteger(0);
    private long lastSampleBytes = 0;
    private long lastSampleTime = System.currentTimeMillis();

    public static class Stats {
        public double speedMBs;
        public double bufferedMB;
        public int activeWorkers;
        public int configuredThreads;
        public int errors;
    }

    public MultiThreadProxy(String remoteUrl, String cookie, long fileSize, int threads) throws IOException {
        this.remoteUrl = remoteUrl;
        this.cookie = cookie;
        this.fileSize = fileSize;
        this.threads = Math.min(128, Math.max(1, threads));
        // 滑动窗口上限 24 片(~48MB), 防止电视盒子或低内存手机 OOM
        this.windowChunks = Math.min(Math.max(this.threads, 8), 24);

        Dispatcher dispatcher = new Dispatcher();
        dispatcher.setMaxRequests(Math.max(64, this.threads * 2));
        dispatcher.setMaxRequestsPerHost(Math.max(64, this.threads * 2));

        this.client = new OkHttpClient.Builder()
                .protocols(Collections.singletonList(Protocol.HTTP_1_1))
                .dispatcher(dispatcher)
                .connectionPool(new ConnectionPool(Math.min(this.threads, 16), 30, TimeUnit.SECONDS))
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build();

        this.fetchPool = Executors.newFixedThreadPool(this.threads);
        this.server = new ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"));
        Thread acceptThread = new Thread(this::acceptLoop, "proxy-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public String getLocalUrl() {
        return "http://127.0.0.1:" + server.getLocalPort() + "/stream";
    }

    public synchronized Stats sampleStats() {
        long now = System.currentTimeMillis();
        long cur = downloadedBytes.get();
        double dt = Math.max(0.1, (now - lastSampleTime) / 1000.0);
        Stats s = new Stats();
        s.speedMBs = (cur - lastSampleBytes) / 1048576.0 / dt;
        s.bufferedMB = Math.max(0, bufferedBytes.get()) / 1048576.0;
        s.activeWorkers = activeWorkers.get();
        s.configuredThreads = threads;
        s.errors = errorCount.get();
        lastSampleBytes = cur;
        lastSampleTime = now;
        return s;
    }

    private void acceptLoop() {
        while (!closed.get()) {
            try {
                Socket s = server.accept();
                s.setTcpNoDelay(true);
                connPool.execute(() -> handleClient(s));
            } catch (IOException e) {
                if (!closed.get()) errorCount.incrementAndGet();
            }
        }
    }

    private void handleClient(Socket socket) {
        final String sessionTag = "s-" + sessionSeq.incrementAndGet();
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final ConcurrentHashMap<Integer, CompletableFuture<byte[]>> window = new ConcurrentHashMap<>();
        try (Socket s = socket) {
            BufferedReader reader = new BufferedReader(new InputStreamReader(s.getInputStream()));
            String reqLine = reader.readLine();
            if (reqLine == null || reqLine.isEmpty()) return;
            String[] parts = reqLine.split(" ");
            String method = parts.length > 0 ? parts[0] : "GET";

            String rangeHeader = null;
            String line;
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                if (line.regionMatches(true, 0, "Range:", 0, 6)) {
                    rangeHeader = line.substring(6).trim();
                }
            }

            long start = 0;
            long end = fileSize - 1;
            boolean isPartial = false;
            if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                isPartial = true;
                String spec = rangeHeader.substring(6).split(",")[0].trim();
                String[] bounds = spec.split("-", -1);
                if (!bounds[0].isEmpty()) start = Long.parseLong(bounds[0]);
                if (bounds.length > 1 && !bounds[1].isEmpty()) {
                    end = Math.min(fileSize - 1, Long.parseLong(bounds[1]));
                }
            }
            if (start < 0 || start >= fileSize || start > end) {
                OutputStream out = s.getOutputStream();
                out.write(("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */" + fileSize + "\r\n\r\n").getBytes());
                out.flush();
                return;
            }

            long contentLength = end - start + 1;
            StringBuilder hdr = new StringBuilder();
            hdr.append(isPartial ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n");
            hdr.append("Accept-Ranges: bytes\r\n");
            hdr.append("Content-Type: application/octet-stream\r\n");
            hdr.append("Content-Length: ").append(contentLength).append("\r\n");
            if (isPartial) {
                hdr.append("Content-Range: bytes ").append(start).append("-").append(end).append("/").append(fileSize).append("\r\n");
            }
            hdr.append("Connection: close\r\n\r\n");

            OutputStream out = s.getOutputStream();
            out.write(hdr.toString().getBytes());
            out.flush();
            if ("HEAD".equalsIgnoreCase(method)) return;

            // 计算分片数量: 第 0 片 512KB, 后续每片 2MB
            final long reqStart = start;
            final long reqEnd = end;
            final int totalChunks;
            if (contentLength <= FIRST_CHUNK) {
                totalChunks = 1;
            } else {
                long rem = contentLength - FIRST_CHUNK;
                totalChunks = 1 + (int) ((rem + NORMAL_CHUNK - 1) / NORMAL_CHUNK);
            }

            // 预调度窗口内分片
            int nextSchedule = 0;
            for (int writeIdx = 0; writeIdx < totalChunks && !closed.get() && !cancelled.get(); writeIdx++) {
                while (nextSchedule < totalChunks && nextSchedule < writeIdx + windowChunks) {
                    final int idx = nextSchedule++;
                    final long cStart = chunkStart(reqStart, idx);
                    final long cEnd = Math.min(reqEnd, chunkEnd(reqStart, idx));
                    CompletableFuture<byte[]> fut = new CompletableFuture<>();
                    window.put(idx, fut);
                    fetchPool.execute(() -> fetchChunk(sessionTag, cStart, cEnd, cancelled, fut));
                }

                CompletableFuture<byte[]> current = window.get(writeIdx);
                byte[] data = current.get();
                window.remove(writeIdx);
                if (data != null) {
                    bufferedBytes.addAndGet(-data.length);
                    out.write(data);
                }
            }
            out.flush();
        } catch (Exception ignored) {
            // 播放器拖动或关闭时会断开 socket, 属于正常行为
        } finally {
            cancelled.set(true);
            cancelByTag(sessionTag);
            // 释放窗口里残留未消费的分片计数
            for (CompletableFuture<byte[]> f : window.values()) {
                if (f.isDone() && !f.isCompletedExceptionally()) {
                    try {
                        byte[] b = f.getNow(null);
                        if (b != null) bufferedBytes.addAndGet(-b.length);
                    } catch (Exception ignored) {}
                }
                f.cancel(true);
            }
            window.clear();
        }
    }

    private static long chunkStart(long reqStart, int idx) {
        if (idx == 0) return reqStart;
        return reqStart + FIRST_CHUNK + (long) (idx - 1) * NORMAL_CHUNK;
    }

    private static long chunkEnd(long reqStart, int idx) {
        if (idx == 0) return reqStart + FIRST_CHUNK - 1;
        return chunkStart(reqStart, idx) + NORMAL_CHUNK - 1;
    }

    private void fetchChunk(
            String sessionTag,
            long start,
            long end,
            AtomicBoolean cancelled,
            CompletableFuture<byte[]> future
    ) {
        if (closed.get() || cancelled.get()) {
            future.cancel(true);
            return;
        }
        activeWorkers.incrementAndGet();
        try {
            int expected = (int) (end - start + 1);
            Exception lastErr = null;
            for (int attempt = 0; attempt < 3 && !closed.get() && !cancelled.get(); attempt++) {
                Request req = new Request.Builder()
                        .url(remoteUrl)
                        .tag(sessionTag)
                        .header("Cookie", cookie)
                        .header("User-Agent", QuarkClient.UA)
                        .header("Referer", "https://pan.quark.cn")
                        .header("Range", "bytes=" + start + "-" + end)
                        .build();
                Call call = client.newCall(req);
                try (Response resp = call.execute()) {
                    if (!resp.isSuccessful()) {
                        lastErr = new IOException("HTTP " + resp.code());
                        errorCount.incrementAndGet();
                        continue;
                    }
                    ResponseBody body = resp.body();
                    if (body == null) {
                        lastErr = new IOException("empty body");
                        continue;
                    }
                    ByteArrayOutputStream bos = new ByteArrayOutputStream(expected);
                    byte[] buf = new byte[64 * 1024];
                    try (InputStream in = body.byteStream()) {
                        int n;
                        while (!closed.get() && !cancelled.get() && (n = in.read(buf)) > 0) {
                            bos.write(buf, 0, n);
                            downloadedBytes.addAndGet(n);
                        }
                    }
                    if (closed.get() || cancelled.get()) {
                        future.cancel(true);
                        return;
                    }
                    byte[] bytes = bos.toByteArray();
                    bufferedBytes.addAndGet(bytes.length);
                    future.complete(bytes);
                    return;
                } catch (Exception e) {
                    lastErr = e;
                    if (!closed.get() && !cancelled.get()) errorCount.incrementAndGet();
                }
            }
            future.completeExceptionally(lastErr != null ? lastErr : new IOException("cancelled"));
        } finally {
            activeWorkers.decrementAndGet();
        }
    }

    private void cancelByTag(String tag) {
        for (Call c : client.dispatcher().queuedCalls()) {
            if (tag.equals(c.request().tag())) c.cancel();
        }
        for (Call c : client.dispatcher().runningCalls()) {
            if (tag.equals(c.request().tag())) c.cancel();
        }
    }

    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        try { server.close(); } catch (IOException ignored) {}
        client.dispatcher().cancelAll();
        fetchPool.shutdownNow();
        connPool.shutdownNow();
        client.connectionPool().evictAll();
    }
}
