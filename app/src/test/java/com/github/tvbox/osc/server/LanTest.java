package com.github.tvbox.osc.server;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Objects;
import java.util.Random;

public class LanTest {
    private static void expect(String header, long size, int status, long start, long length, String contentRange) {
        FileRange actual = FileRange.parse(header, size);
        assert actual.status == status && actual.start == start && actual.length == length
                && Objects.equals(contentRange, actual.contentRange) : header + " => " + actual.contentRange;
    }

    public static void main(String[] args) throws Exception {
        expect(null, 0, 200, 0, 0, null);
        expect(null, 10, 200, 0, 10, null);
        expect("items=1-2", 10, 200, 0, 10, null);
        expect("bytes=1-2,5-8", 10, 200, 0, 10, null);
        expect("bytes=0-0", 10, 206, 0, 1, "bytes 0-0/10");
        expect("bytes=3-5", 10, 206, 3, 3, "bytes 3-5/10");
        expect("bytes=8-999", 10, 206, 8, 2, "bytes 8-9/10");
        expect("Bytes=9-", 10, 206, 9, 1, "bytes 9-9/10");
        expect("bytes=-2", 10, 206, 8, 2, "bytes 8-9/10");
        expect("bytes=-12", 10, 206, 0, 10, "bytes 0-9/10");
        expect("bytes=4294967296-", 4294967300L, 206, 4294967296L, 4, "bytes 4294967296-4294967299/4294967300");
        expect("bytes=4-999999999999999999999", 10, 206, 4, 6, "bytes 4-9/10");
        expect("bytes=0-", 0, 416, 0, 0, "bytes */0");
        for (String bad : new String[]{"10-", "7-2", "-0", "-", "a-b", "2--3", "+2-3", "999999999999999999999-"}) {
            expect("bytes=" + bad, 10, 416, 0, 0, "bytes */10");
        }
        System.out.println("PASS single byte ranges and full-response fallback");

        File root = Files.createTempDirectory("transfer").toFile();
        File directory = new File(root, "Transfer");
        File source = new File(root, "input");
        byte[] bytes = new byte[150_000];
        new Random(1).nextBytes(bytes);
        try {
            Files.createDirectory(directory.toPath());
            Files.write(source.toPath(), bytes);
            File first = TransferStore.save(directory, "电影.mp4", source.getPath());
            File other = TransferStore.save(directory, "电影.mp4", "");
            assert other.getName().equals("电影 (1).mp4") && other.isFile() && other.length() == 0;
            assert Arrays.equals(bytes, Files.readAllBytes(first.toPath()));
            try {
                TransferStore.save(directory, "failed.mp4", new File(root, "missing").getPath());
                throw new AssertionError("Unreadable source reported success");
            } catch (IOException expected) {
                assert root.list().length == 2 && directory.list().length == 2;
            }
        } finally {
            for (File file : directory.listFiles()) Files.delete(file.toPath());
            directory.delete();
            source.delete();
            Files.delete(root.toPath());
        }
        System.out.println("PASS transfer copy, duplicate names, empty file, failure cleanup");
    }
}
