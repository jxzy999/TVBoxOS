package com.github.tvbox.osc.server;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One byte interval, inclusive on both ends. */
final class FileRange {
    private static final Pattern INTERVAL = Pattern.compile("([0-9]*)-([0-9]*)");

    final int status;
    final long start;
    final long length;
    final String contentRange;

    private FileRange(int status, long start, long length, String contentRange) {
        this.status = status;
        this.start = start;
        this.length = length;
        this.contentRange = contentRange;
    }

    static FileRange parse(String header, long size) {
        String value = header == null ? "" : header.trim();
        // Ignore unsupported units and multipart ranges rather than serving just the first part.
        if (!value.regionMatches(true, 0, "bytes=", 0, 6) || value.indexOf(',') >= 0) {
            return new FileRange(200, 0, size, null);
        }
        Matcher match = INTERVAL.matcher(value.substring(6).trim());
        if (size == 0 || !match.matches()) return unsatisfiable(size);

        String first = match.group(1);
        String last = match.group(2);
        long start;
        long end = size - 1;
        if (first.isEmpty()) {
            if (last.isEmpty()) return unsatisfiable(size);
            start = Math.max(0, size - number(last));
        } else {
            start = number(first);
            if (!last.isEmpty()) end = Math.min(end, number(last));
        }
        if (start > end) return unsatisfiable(size);
        return new FileRange(206, start, end - start + 1, "bytes " + start + "-" + end + "/" + size);
    }

    private static long number(String digits) {
        try {
            return Long.parseLong(digits);
        } catch (NumberFormatException overflow) {
            // Digits were validated above. Oversized end offsets and suffixes cover the rest of the file.
            return Long.MAX_VALUE;
        }
    }

    private static FileRange unsatisfiable(long size) {
        return new FileRange(416, 0, 0, "bytes */" + size);
    }
}
