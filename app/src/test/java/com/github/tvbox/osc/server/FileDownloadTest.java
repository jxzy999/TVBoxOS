package com.github.tvbox.osc.server;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import fi.iki.elonen.NanoHTTPD;

public class FileDownloadTest {
    private static void check(int port, String method, String headers, int status, int length,
                              String contentRange, String body) throws IOException {
        try (Socket client = new Socket("127.0.0.1", port)) {
            client.setSoTimeout(3000);
            String request = method + " /file/test HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n"
                    + "Accept-Encoding: gzip\r\n" + headers + "\r\n";
            client.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
            InputStream input = client.getInputStream();
            ByteArrayOutputStream result = new ByteArrayOutputStream();
            int c;
            while ((c = input.read()) != -1) result.write(c);
            String response = result.toString("US-ASCII");
            assert response.startsWith("HTTP/1.1 " + status + " ") : response;
            assert response.contains("Accept-Ranges: bytes\r\n") : response;
            assert response.contains("Content-Length: " + length + "\r\n") : response;
            assert contentRange == null ? !response.contains("Content-Range:")
                    : response.contains("Content-Range: " + contentRange + "\r\n") : response;
            assert body.equals(response.split("\r\n\r\n", 2)[1]) : response;
        }
    }

    public static void main(String[] args) throws Exception {
        File file = File.createTempFile("sample", ".mp4");
        NanoHTTPD server = new NanoHTTPD("127.0.0.1", 0) {
            @Override public Response serve(IHTTPSession session) {
                try {
                    return FileDownload.serve(file, session);
                } catch (IOException e) {
                    throw new AssertionError(e);
                }
            }
        };
        try {
            Files.write(file.toPath(), "0123456789".getBytes(StandardCharsets.US_ASCII));
            server.start(3000, true);
            int port = server.getListeningPort();
            check(port, "GET", "", 200, 10, null, "0123456789");
            check(port, "GET", "Range: bytes=3-5\r\n", 206, 3, "bytes 3-5/10", "345");
            check(port, "GET", "Range: bytes=-2\r\n", 206, 2, "bytes 8-9/10", "89");
            check(port, "GET", "Range: bytes=10-\r\n", 416, 0, "bytes */10", "");
            check(port, "GET", "Range: bytes=1-\r\nIf-Range: \"old\"\r\n", 200, 10, null, "0123456789");
            check(port, "HEAD", "Range: bytes=2-3\r\n", 200, 10, null, "");
            System.out.println("PASS local HTTP GET, HEAD, 206, 416, If-Range");
        } finally {
            server.stop();
            Files.delete(file.toPath());
        }
    }
}
