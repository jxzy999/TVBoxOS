package com.github.tvbox.osc.api;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** 保存成功应用过的内容。网络错误和无效响应共用同一份回退逻辑。 */
final class ConfigCache {
    enum Result { INVALID, READY, COLLECTION }

    interface Loader {
        Result apply(String content);
    }

    private final File file;
    private final File shared;
    private final Loader loader;

    ConfigCache(File file, boolean live, Loader loader) {
        // 旧版共用配置文件。直播可读其中的 lives，但独立订阅更新不能覆盖点播站点。
        this.shared = live ? file : null;
        this.file = live ? new File(file.getPath() + ".live") : file;
        this.loader = loader;
    }

    Result restore() {
        if (shared == null) return restore(file);
        boolean sharedFirst = shared.lastModified() > file.lastModified();
        Result result = restore(sharedFirst ? shared : file);
        return result == Result.INVALID ? restore(sharedFirst ? file : shared) : result;
    }

    private Result restore(File file) {
        if (!file.isFile()) return Result.INVALID;
        try (InputStreamReader in = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
            StringBuilder text = new StringBuilder();
            char[] buffer = new char[4096];
            int count;
            while ((count = in.read(buffer)) != -1) text.append(buffer, 0, count);
            return apply(text.toString());
        } catch (IOException e) {
            return Result.INVALID;
        }
    }

    Result update(String content) {
        Result result = apply(content);
        if (result != Result.INVALID) {
            // 同目录写完再替换，磁盘写满或中途退出时保留上一份可用缓存。
            File temp = null;
            try {
                temp = File.createTempFile("config-", ".tmp", file.getParentFile());
                try (FileOutputStream out = new FileOutputStream(temp)) {
                    out.write(content.getBytes(StandardCharsets.UTF_8));
                }
                if (!temp.renameTo(file)) throw new IOException("Cannot replace config cache");
            } catch (IOException e) {
                // 存储故障不影响本次已经成功的配置加载。
                e.printStackTrace();
            } finally {
                if (temp != null && temp.exists()) temp.delete();
            }
        }
        return result;
    }

    private Result apply(String content) {
        if (content == null || content.trim().isEmpty()) return Result.INVALID;
        try {
            return loader.apply(content);
        } catch (RuntimeException e) {
            return Result.INVALID;
        }
    }
}
