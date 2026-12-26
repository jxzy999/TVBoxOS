package com.github.tvbox.osc.server;

import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import fi.iki.elonen.NanoHTTPD;
import fi.iki.elonen.NanoHTTPD.Method;
import fi.iki.elonen.NanoHTTPD.Response;
import fi.iki.elonen.NanoHTTPD.Response.Status;

/** Only a fixed diagnostic snapshot is served. Request data never selects a file. */
final class LogDownload {
    interface Snapshot {
        InputStream open() throws IOException;
    }

    static Response serve(String path, Method method, boolean allowed, Snapshot snapshot) {
        Response response;
        if (!"/diagnostics/playback.jsonl".equals(path)) {
            response = message(Status.NOT_FOUND, "");
        } else if (method != Method.GET) {
            response = message(Status.METHOD_NOT_ALLOWED, "");
            response.addHeader("Allow", "GET");
        } else if (!allowed) {
            response = message(Status.FORBIDDEN, "请先在投影仪「设置 → 性能日志」中允许下载，有效期 15 分钟。");
        } else {
            try {
                // NanoHTTPD owns the stream and closes it when the response finishes.
                response = NanoHTTPD.newChunkedResponse(Status.OK, "application/x-ndjson; charset=utf-8",
                        snapshot.open());
                String timestamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
                response.addHeader("Content-Disposition", "attachment; filename=\"TVBox-X3-" + timestamp + ".jsonl\"");
            } catch (IOException | SecurityException e) {
                response = message(Status.SERVICE_UNAVAILABLE, "暂时无法读取性能日志，请稍后重试。");
            }
        }
        response.addHeader("Cache-Control", "private, no-store");
        response.addHeader("Pragma", "no-cache");
        response.addHeader("X-Content-Type-Options", "nosniff");
        response.addHeader("Cross-Origin-Resource-Policy", "same-origin");
        return response;
    }

    private static Response message(Status status, String text) {
        return NanoHTTPD.newFixedLengthResponse(status, "text/plain; charset=utf-8", text);
    }
}
