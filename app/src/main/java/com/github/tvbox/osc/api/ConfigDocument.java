package com.github.tvbox.osc.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.Iterator;

/** 在清除当前站点、播放规则和插件之前检查配置会直接读取的字段。 */
final class ConfigDocument {
    private ConfigDocument() {}

    static JsonObject parse(String content) {
        JsonObject root = JsonParser.parseString(content).getAsJsonObject();
        if (!root.has("sites")) throw new IllegalArgumentException("Missing sites");
        JsonArray sites = root.getAsJsonArray("sites");
        for (Iterator<JsonElement> it = sites.iterator(); it.hasNext();) {
            JsonElement element = it.next();
            if (!element.isJsonObject()) {
                it.remove();
                continue;
            }
            JsonObject site = element.getAsJsonObject();
            if (!hasText(site, "key") || !hasText(site, "api") || !hasText(site, "type")) {
                it.remove();
                continue;
            }
            site.get("type").getAsInt();
            if (site.has("name")) site.get("name").getAsString();
        }
        if (sites.size() == 0 && !hasLives(root)) {
            throw new IllegalArgumentException("No usable sites or live sources");
        }
        if (root.has("parses")) {
            for (JsonElement item : root.getAsJsonArray("parses")) {
                JsonObject parser = item.getAsJsonObject();
                parser.get("name").getAsString();
                parser.get("url").getAsString();
                if (parser.has("ext")) parser.getAsJsonObject("ext");
            }
        }
        if (root.has("doh")) {
            for (JsonElement item : root.getAsJsonArray("doh")) {
                JsonObject dns = item.getAsJsonObject();
                if (dns.has("name")) dns.get("name").getAsString();
            }
        }
        if (root.has("rules")) {
            for (JsonElement item : root.getAsJsonArray("rules")) {
                JsonObject rule = item.getAsJsonObject();
                if (rule.has("host")) {
                    rule.get("host").getAsString();
                    checkStrings(rule, "rule", "filter");
                }
                if (rule.has("hosts") && (rule.has("regex") || rule.has("script"))) {
                    checkStrings(rule, "hosts", "regex", "script");
                }
            }
        }
        checkStrings(root, "hosts", "ads");
        return root;
    }

    private static boolean hasText(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive()
                && !object.get(key).getAsString().trim().isEmpty();
    }

    private static void checkStrings(JsonObject object, String... keys) {
        for (String key : keys) {
            if (!object.has(key)) continue;
            for (JsonElement entry : object.getAsJsonArray(key)) entry.getAsString();
        }
    }

    static boolean hasLives(JsonObject root) {
        return root.has("lives") && root.getAsJsonArray("lives").size() > 0;
    }

    static int liveIndex(JsonObject root, int preferred) {
        if (!hasLives(root)) return -1;
        JsonArray groups = root.getAsJsonArray("lives");
        int index = preferred >= 0 && preferred < groups.size() ? preferred : 0;
        JsonObject group = groups.get(index).getAsJsonObject();
        if (!hasText(group, "url") && !hasText(group, "api") && !group.toString().contains("proxy://")) {
            throw new IllegalArgumentException("Missing live source");
        }
        return index;
    }
}
