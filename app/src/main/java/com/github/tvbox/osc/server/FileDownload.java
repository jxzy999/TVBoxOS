package com.github.tvbox.osc.server;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

import fi.iki.elonen.NanoHTTPD;
import fi.iki.elonen.NanoHTTPD.Response;

final class FileDownload {
    static Response serve(File file, NanoHTTPD.IHTTPSession session) throws IOException {
        boolean head = session.getMethod() == NanoHTTPD.Method.HEAD;
        // Without a matching validator, If-Range requires the full representation.
        String header = head || session.getHeaders().containsKey("if-range")
                ? null : session.getHeaders().get("range");
        FileRange range = FileRange.parse(header, file.length());

        // NanoHTTPD 2.3.1 still reads fixed-length bodies on HEAD. Provide an empty stream.
        InputStream body = new ByteArrayInputStream(new byte[0]);
        if (!head && range.length > 0) {
            FileInputStream input = new FileInputStream(file);
            try {
                if (range.start > 0) input.getChannel().position(range.start);
                body = input;
            } catch (IOException e) {
                input.close();
                throw e;
            }
        }
        // NanoHTTPD limits the read to the requested length and closes the stream.
        Response response = NanoHTTPD.newFixedLengthResponse(Response.Status.lookup(range.status),
                "application/octet-stream", body, range.length);
        response.addHeader("Accept-Ranges", "bytes");
        if (range.contentRange != null) response.addHeader("Content-Range", range.contentRange);
        return response;
    }
}
