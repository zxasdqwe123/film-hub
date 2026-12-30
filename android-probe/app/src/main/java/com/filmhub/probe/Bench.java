package com.filmhub.probe;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.atomic.AtomicLong;

/** 多线程 Range 下载测速: 把文件按分片分给 N 个线程, 统计固定时长内的总吞吐。 */
public class Bench {
    public static double run(String url, String cookie, long fileSize, int threads, int seconds, int chunkMB, long maxBytes) throws Exception {
        final long chunk = chunkMB * 1024L * 1024L;
        final AtomicLong next = new AtomicLong(0), bytes = new AtomicLong(0);
        final long cap = maxBytes;
        final long deadline = System.currentTimeMillis() + seconds * 1000L;
        Thread[] ts = new Thread[threads];
        for (int t = 0; t < threads; t++) {
            ts[t] = new Thread(() -> {
                byte[] buf = new byte[64 * 1024];
                while (System.currentTimeMillis() < deadline && bytes.get() < cap) {
                    long start = next.getAndAdd(chunk);
                    if (start >= fileSize) return;
                    long end = Math.min(start + chunk, fileSize) - 1;
                    try {
                        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                        c.setConnectTimeout(10000); c.setReadTimeout(15000);
                        c.setRequestProperty("Cookie", cookie);
                        c.setRequestProperty("User-Agent", Quark.UA);
                        c.setRequestProperty("Referer", "https://pan.quark.cn");
                        c.setRequestProperty("Range", "bytes=" + start + "-" + end);
                        try (InputStream in = c.getInputStream()) {
                            int n;
                            while ((n = in.read(buf)) > 0) {
                                bytes.addAndGet(n);
                                if (System.currentTimeMillis() >= deadline || bytes.get() >= cap) break;
                            }
                        }
                        c.disconnect();
                    } catch (Exception e) { /* 单个分片失败忽略, 以实际吞吐为准 */ }
                }
            });
            ts[t].start();
        }
        long t0 = System.currentTimeMillis();
        for (Thread t : ts) t.join();
        double sec = Math.max(0.5, (System.currentTimeMillis() - t0) / 1000.0);
        return bytes.get() / 1048576.0 / sec;
    }
}
