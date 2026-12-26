package com.github.tvbox.osc.diagnostics;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

public final class LogStoreTest {
    private static String row(int n) {
        return LogStore.encode(1000 + n, n, "run1", "sample", "frames", n);
    }

    private static void checkSnapshot(InputStream snapshot, int... numbers) throws IOException {
        try (InputStream in = snapshot) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            // Mix scalar and buffered reads, including reads spanning rotation boundaries.
            int first = in.read();
            if (first != -1) bytes.write(first);
            byte[] buffer = new byte[19];
            int count;
            while ((count = in.read(buffer)) > 0) bytes.write(buffer, 0, count);
            assert count == -1;
            StringBuilder expected = new StringBuilder();
            for (int n : numbers) expected.append(row(n)).append('\n');
            String actual = bytes.toString("UTF-8");
            assert actual.equals(expected.toString()) : "Expected " + expected + " but got " + actual;
        }
    }

    private static void rotation(Path folder) throws IOException {
        long limit = (row(1) + "\n").getBytes(StandardCharsets.UTF_8).length * 2L;
        LogStore store = new LogStore(folder.toFile(), limit);
        checkSnapshot(store.snapshot());
        store.append(row(1));
        try (InputStream downloading = store.snapshot()) {
            store.append(row(2)); // Exactly fills the current file.
            checkSnapshot(downloading, 1);
        }
        store.append(row(3));
        checkSnapshot(store.snapshot(), 1, 2, 3);
        try (InputStream downloading = store.snapshot()) {
            store.append(row(4));
            store.append(row(5)); // Replaces the older file while both descriptors are open.
            checkSnapshot(store.snapshot(), 3, 4, 5);
            checkSnapshot(downloading, 1, 2, 3);
        }
        LogStore restarted = new LogStore(folder.toFile(), limit);
        try {
            restarted.append(row(6) + row(6) + row(6));
            throw new AssertionError("Oversized event accepted");
        } catch (IOException expected) {
            checkSnapshot(restarted.snapshot(), 3, 4, 5);
        }
        try (InputStream downloading = restarted.snapshot()) {
            restarted.clear();
            checkSnapshot(new LogStore(folder.toFile(), limit).snapshot());
            restarted.append(row(6));
            checkSnapshot(restarted.snapshot(), 6);
            checkSnapshot(downloading, 3, 4, 5);
        }
        restarted.clear();
    }

    private static void interruptedWrite(Path folder) throws IOException {
        Path current = folder.resolve("performance.jsonl");
        byte[] fragment = "{\"t\":10".getBytes(StandardCharsets.UTF_8);
        Files.write(current, fragment);
        checkSnapshot(new LogStore(folder.toFile(), 1024).snapshot());
        Files.write(current, (row(1) + "\n").getBytes(StandardCharsets.UTF_8));
        Files.write(current, fragment, StandardOpenOption.APPEND);
        // Downloads must be valid after restart even if recording is paused.
        checkSnapshot(new LogStore(folder.toFile(), 1024).snapshot(), 1);
        Files.write(current, fragment, StandardOpenOption.APPEND);
        LogStore resumed = new LogStore(folder.toFile(), 1024);
        resumed.append(row(2));
        checkSnapshot(resumed.snapshot(), 1, 2);
    }

    private static void encoding() {
        String line = LogStore.encode(123, 90, "run1", "sample",
                "decoder", "OMX.google.h264.decoder", "video", "video/avc", "audio", "audio/mp4a-latm",
                "enabled", true, "fps", 23.976, "frames", 9876543210L,
                "t", 0, "type", "other", "frames", 0,
                "nan", Double.NaN, "inf", Float.POSITIVE_INFINITY, "neg", Double.NEGATIVE_INFINITY,
                "url", "https://example.org/playlist?token=private", "path", "/sdcard/Movies/",
                "injection", "line1\nline2", "tooLong", new String(new char[161]).replace('\0', 'A'),
                "error", new IOException("private"), "missing", null, "unpaired");
        JsonObject json = JsonParser.parseString(line).getAsJsonObject();
        assert json.get("t").getAsLong() == 123 && json.get("elapsedMs").getAsLong() == 90;
        assert json.get("run").getAsString().equals("run1");
        assert json.get("type").getAsString().equals("sample");
        assert json.get("decoder").getAsString().equals("OMX.google.h264.decoder");
        assert json.get("video").getAsString().equals("video/avc");
        assert json.get("audio").getAsString().equals("audio/mp4a-latm");
        assert json.get("enabled").getAsBoolean();
        assert json.get("fps").getAsDouble() == 23.976;
        assert json.get("frames").getAsLong() == 9876543210L;
        for (String key : Arrays.asList("nan", "inf", "neg", "url", "path", "injection", "tooLong",
                "error", "missing", "unpaired")) assert !json.has(key) : line;
        assert !line.contains("\n") && !line.contains("private");
    }

    public static void main(String[] args) throws Exception {
        encoding();
        Path folder = Files.createTempDirectory("x3-logs-");
        try {
            rotation(folder);
            interruptedWrite(folder);
        } finally {
            new LogStore(folder.toFile(), 1024).clear();
            Files.delete(folder);
        }
        System.out.println("PASS log JSON filtering, rotation, snapshots, restart, partial writes and clear");
    }
}
