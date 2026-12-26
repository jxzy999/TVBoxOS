package com.github.tvbox.osc.server;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import fi.iki.elonen.NanoHTTPD;

public final class LogDownloadTest {
    private static final String PATH = "/diagnostics/playback.jsonl";
    private static final String RECORD = "{\"type\":\"播放\"}\n";

    private static void check(int port, String path, String method, int expected, String content) throws Exception {
        HttpURLConnection http = (HttpURLConnection) new URL("http://127.0.0.1:" + port + path).openConnection();
        http.setConnectTimeout(3000);
        http.setReadTimeout(3000);
        http.setRequestMethod(method);
        try {
            assert http.getResponseCode() == expected : http.getResponseCode();
            assert http.getHeaderField("Cache-Control").contains("no-store");
            assert http.getHeaderField("Access-Control-Allow-Origin") == null;
            assert "nosniff".equals(http.getHeaderField("X-Content-Type-Options"));
            String attachment = http.getHeaderField("Content-Disposition");
            if (expected == 200) {
                assert attachment.matches("attachment; filename=\"TVBox-X3-[0-9]{8}-[0-9]{6}\\.jsonl\"");
                assert http.getContentType().startsWith("application/x-ndjson");
            } else {
                assert attachment == null;
                if (expected == 405) assert "GET".equals(http.getHeaderField("Allow"));
            }
            if (content == null) return;
            try (InputStream in = expected == 200 ? http.getInputStream() : http.getErrorStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                int next;
                while ((next = in.read()) != -1) out.write(next);
                assert content.equals(out.toString("UTF-8")) : out.toString("UTF-8");
            }
        } finally {
            http.disconnect();
        }
    }

    public static void main(String[] args) throws Exception {
        AtomicBoolean allowed = new AtomicBoolean();
        AtomicInteger opened = new AtomicInteger();
        NanoHTTPD server = new NanoHTTPD("127.0.0.1", 0) {
            @Override public Response serve(IHTTPSession session) {
                return LogDownload.serve(session.getUri(), session.getMethod(), allowed.get(), () -> {
                    if (opened.incrementAndGet() > 1) throw new IOException("private storage path");
                    return new ByteArrayInputStream(RECORD.getBytes(StandardCharsets.UTF_8));
                });
            }
        };
        try {
            server.start(3000, true);
            int port = server.getListeningPort();
            String guide = "请先在投影仪「设置 → 性能日志」中允许下载，有效期 15 分钟。";
            check(port, PATH, "GET", 403, guide);
            allowed.set(true);
            check(port, "/diagnostics/", "GET", 404, null);
            check(port, PATH, "POST", 405, null);
            assert opened.get() == 0;
            check(port, PATH, "GET", 200, RECORD);
            check(port, PATH, "GET", 503, "暂时无法读取性能日志，请稍后重试。");
            allowed.set(false);
            check(port, PATH, "GET", 403, guide);
            assert opened.get() == 2;
            System.out.println("PASS local HTTP log download, gate, expiry, headers and storage failure");
        } finally {
            server.stop();
        }
    }
}
