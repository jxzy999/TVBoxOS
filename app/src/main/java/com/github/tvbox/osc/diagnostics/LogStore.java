package com.github.tvbox.osc.diagnostics;

import com.google.gson.JsonObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/** Append-only files. On Android an open descriptor survives rename/unlink during a download. */
final class LogStore {
    private static final Pattern LABEL = Pattern.compile("[a-zA-Z0-9_.+ $,()\\-]{1,160}");
    private final File current;
    private final File previous;
    private final long limit;
    private boolean checkTail = true;

    LogStore(File folder, long limit) {
        current = new File(folder, "performance.jsonl");
        previous = new File(folder, "performance.previous.jsonl");
        this.limit = limit;
    }

    // Only controlled event names, labels, class names and numeric metrics. Never serialize an
    // object, URL, exception message, file name supplied by a user or a raw Android log line.
    static String encode(long wall, long elapsed, String run, String type, Object... fields) {
        JsonObject row = new JsonObject();
        row.addProperty("t", wall);
        row.addProperty("elapsedMs", elapsed);
        row.addProperty("run", run);
        row.addProperty("type", type);
        for (int i = 0; i + 1 < fields.length; i += 2) {
            String key = (String) fields[i];
            Object v = fields[i + 1];
            if (row.has(key)) continue;
            if (v instanceof Boolean) row.addProperty(key, (Boolean) v);
            if (v instanceof Number) {
                double n = ((Number) v).doubleValue();
                if (!Double.isNaN(n) && !Double.isInfinite(n)) row.addProperty(key, (Number) v);
            }
            if (v instanceof String) {
                String s = (String) v;
                if (LABEL.matcher(s).matches() || s.matches("(video|audio)/[a-zA-Z0-9_.+\\-]{1,60}"))
                    row.addProperty(key, s);
            }
        }
        return row.toString();
    }

    private void repairTail() throws IOException {
        if (checkTail && current.isFile()) {
            // A force-stop or full disk can leave the last line incomplete.
            try (RandomAccessFile file = new RandomAccessFile(current, "rw")) {
                long length = file.length();
                while (length > 0) {
                    file.seek(length - 1);
                    if (file.read() == '\n') break;
                    length--;
                }
                if (length != file.length()) file.setLength(length);
            }
        }
        checkTail = false;
    }

    synchronized void append(String line) throws IOException {
        repairTail();
        byte[] data = (line + "\n").getBytes(StandardCharsets.UTF_8);
        if (data.length > limit) throw new IOException("Event too large");
        if (current.length() + data.length > limit) {
            if (!current.renameTo(previous)) throw new IOException("Log rotation failed");
        }
        try (FileOutputStream out = new FileOutputStream(current, true)) {
            out.write(data);
        } catch (IOException e) {
            checkTail = true;
            throw e;
        }
    }

    synchronized InputStream snapshot() throws IOException {
        // Recording can be paused when a new process exports the previous session.
        repairTail();
        InputStream older = previous.isFile() ? new Prefix(previous) : null;
        try {
            InputStream newer = current.isFile() ? new Prefix(current) :
                    new java.io.ByteArrayInputStream(new byte[0]);
            return older == null ? newer : new SequenceInputStream(older, newer);
        } catch (IOException e) {
            if (older != null) older.close();
            throw e;
        }
    }

    synchronized void clear() throws IOException {
        for (File file : new File[]{previous, current}) {
            if (file.exists() && !file.delete()) throw new IOException("Could not clear log");
        }
    }

    private static final class Prefix extends FilterInputStream {
        private long left;
        Prefix(File file) throws IOException {
            super(new FileInputStream(file));
            left = file.length();
        }
        @Override public int read() throws IOException {
            if (left == 0) return -1;
            int value = super.read();
            if (value >= 0) left--;
            return value;
        }
        @Override public int read(byte[] buffer, int offset, int count) throws IOException {
            if (count == 0) return 0;
            if (left == 0) return -1;
            int n = super.read(buffer, offset, (int) Math.min(count, left));
            if (n > 0) left -= n;
            return n;
        }
        @Override public long skip(long n) throws IOException {
            long skipped = super.skip(Math.min(n, left));
            left -= skipped;
            return skipped;
        }
        @Override public int available() throws IOException {
            return (int) Math.min(left, super.available());
        }
    }
}
