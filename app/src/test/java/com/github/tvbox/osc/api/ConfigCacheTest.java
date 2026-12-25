package com.github.tvbox.osc.api;

import com.google.gson.JsonObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static com.github.tvbox.osc.api.ConfigCache.Result.INVALID;
import static com.github.tvbox.osc.api.ConfigCache.Result.READY;

public final class ConfigCacheTest {
    private static final String SITE = "{\"key\":\"lan\",\"api\":\"http://localhost/api\",\"type\":1}";
    private static final String CONFIG = "{\"sites\":[" + SITE + "],\"lives\":[]}";

    public static void main(String[] args) throws IOException {
        JsonObject vod = ConfigDocument.parse(CONFIG);
        assert !vod.has("spider") && ConfigDocument.liveIndex(vod, 0) == -1;
        JsonObject mixed = ConfigDocument.parse("{\"sites\":[null,{}, " + SITE + "]}");
        assert mixed.getAsJsonArray("sites").size() == 1;
        assert ConfigDocument.liveIndex(mixed, 3) == -1;
        JsonObject live = ConfigDocument.parse("{\"sites\":[],\"lives\":[{\"url\":\"./a.m3u\"},{\"api\":\"./b.m3u\"}]}");
        assert ConfigDocument.liveIndex(live, -1) == 0;
        assert ConfigDocument.liveIndex(live, 2) == 0;
        assert ConfigDocument.liveIndex(live, 1) == 1;

        File dir = Files.createTempDirectory("config-test").toFile();
        File file = new File(dir, "current");
        ConfigCache cache = new ConfigCache(file, false, json -> {
            ConfigDocument.liveIndex(ConfigDocument.parse(json), 0);
            return READY;
        });
        assert cache.restore() == INVALID;
        assert cache.update(CONFIG) == READY;
        for (String bad : new String[]{"", "null", "<html>error</html>", "{", "{}",
                "{\"sites\":[{}]}", "{\"sites\":[],\"lives\":[]}",
                "{\"sites\":[" + SITE + "],\"parses\":[{}]}",
                "{\"sites\":[" + SITE + "],\"rules\":[{\"host\":\"*\",\"filter\":{}}]}",
                "{\"sites\":[" + SITE + "],\"lives\":[null]}"}) {
            assert cache.update(bad) == INVALID : bad;
            assert cache.restore() == READY;
            assert CONFIG.equals(read(file)) : "Invalid response overwrote the cache";
        }
        String updated = CONFIG.replace("localhost", "example.test");
        assert cache.update(updated) == READY;
        assert updated.equals(read(file)) && dir.list().length == 1;
        ConfigCache liveCache = new ConfigCache(file, true, json ->
                "live playlist".equals(json) || updated.equals(json) ? READY : INVALID);
        assert liveCache.restore() == READY; // 支持旧版共享缓存
        assert liveCache.update("live playlist") == READY;
        assert updated.equals(read(file));  // 独立直播更新不破坏点播配置
        Files.write(file.toPath(), new byte[]{'{'});
        assert cache.restore() == INVALID;
        assert liveCache.restore() == READY;
        Files.delete(Paths.get(file.getPath() + ".live"));
        Files.delete(file.toPath());
        Files.delete(dir.toPath());
        System.out.println("PASS site and live config validation, update and cache recovery");

        for (String path : args) {
            JsonObject config = ConfigDocument.parse(read(Paths.get(path).toFile()));
            ConfigDocument.liveIndex(config, 0);
            System.out.println("PASS " + path + " (" + config.getAsJsonArray("sites").size() + " sites)");
        }
    }

    private static String read(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
}
