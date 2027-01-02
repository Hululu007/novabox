// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.hiker;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 海阔视界 (HikerView) source detection & conversion.
 *
 * <p>Recognises the three shapes a Hiker source arrives in — share tokens
 * ({@code ￥home_rule_url￥<url>}), rule repository collections (a JSON array of
 * {@code {title,url}} entries, optionally nested under {@code rules}/{@code list}/{@code data}),
 * and single rule documents ({@code var rule = {...}} scripts or plain rule JSON objects) — and
 * converts them into NovaBox DRPY sites ({@code type:3, api:"csp_Drpy"}) that run through the
 * existing CatPaw DRPY pipeline. Plain {@code var rule} scripts are already recognised by the
 * config parsers; this class only covers the shapes they miss.
 *
 * <p>Shared by every edition; must stay Android API 14+ compatible (no java.util.Base64, no
 * streams, no java.time).
 */
public final class HikerSources {
    private HikerSources() {}

    /** 海阔分享口令：￥home_rule_url￥https://... （允许前后带说明文字）。 */
    private static final Pattern TOKEN_URL =
            Pattern.compile("[￥＄]\\s*home_rule_url\\s*[￥＄]\\s*(https?://[^\\s￥＄,，;；]+)");

    /** Rule document markers; a rule JSON needs the title plus at least one structural field. */
    private static final String[] RULE_MARKERS = {
        "host", "url", "homeUrl", "searchUrl", "class_parse", "class_name", "一级", "二级",
        "搜索", "预处理", "推荐", "lazy", "play_parse", "double", "filterable", "filter_url"
    };

    /** Keys that may hold a rule repository list inside a JSON object. */
    private static final String[] REPO_KEYS = {"rules", "list", "data"};

    /** Maximum rules converted from one repository payload. */
    private static final int MAX_REPO_ITEMS = 300;

    // ---------------------------------------------------------------- 口令

    /** True when the text contains a {@code ￥home_rule_url￥<url>} share token. */
    public static boolean isHikerToken(String text) {
        return hikerTokenUrl(text) != null;
    }

    /** Extracts the first HTTP(S) rule address from a share token, or null. */
    public static String hikerTokenUrl(String text) {
        if (text == null) return null;
        Matcher matcher = TOKEN_URL.matcher(text);
        while (matcher.find()) {
            String url = matcher.group(1).trim();
            if (isHttp(url)) return url;
        }
        return null;
    }

    /** Builds a single DRPY site for a share-token rule address. */
    public static JSONObject tokenSite(String ruleUrl) throws Exception {
        return site(ruleUrl, defaultName(ruleUrl));
    }

    // ------------------------------------------------------------ 单条规则

    /**
     * True when the JSON object looks like a single Hiker/DRPY rule document (has a title plus
     * structural markers, and is not a NovaBox/TVBox config).
     */
    public static boolean isHikerRuleJson(JSONObject root) {
        if (root == null || root.has("sites") || root.has("lives")) return false;
        if (!isText(root.opt("title"))) return false;
        int markers = 0;
        for (String key : RULE_MARKERS) {
            Object value = root.opt(key);
            if (value instanceof String) {
                if (!((String) value).trim().isEmpty()) markers++;
            } else if (value instanceof JSONArray) {
                markers++;
            }
        }
        return markers >= 2;
    }

    /** Wraps a rule JSON document into a one-site config (local rule content pipeline). */
    public static JSONObject ruleJsonConfig(String ruleText, String origin) throws Exception {
        String title = extractRuleTitle(ruleText, origin);
        JSONObject site =
                site("var rule = " + ruleText.trim() + ";", title)
                        .put("api", "csp_LocalRule.js");
        return new JSONObject().put("sites", new JSONArray().put(site));
    }

    /** Wraps a raw {@code var rule = ...} script into a one-site config. */
    public static JSONObject ruleScriptConfig(String ruleText) throws Exception {
        JSONObject site = site(ruleText, extractRuleTitle(ruleText, ""));
        return new JSONObject().put("sites", new JSONArray().put(site));
    }

    // ---------------------------------------------------------- 仓合集列表

    /**
     * True when the JSON text is a Hiker rule repository payload: a top-level array (of
     * {@code {title,url}} objects or rule URLs) or an object holding such an array under
     * {@code rules}/{@code list}/{@code data}. Config payloads (containing {@code sites}) never
     * qualify.
     */
    public static boolean isHikerRepoJson(String text) {
        JSONArray items = repoItems(text);
        return items != null && repoItemCount(items) > 0;
    }

    /**
     * Converts a rule repository payload into a NovaBox config with one DRPY site per rule.
     * Items with unusable addresses are skipped; conversion never throws on malformed entries.
     */
    public static JSONObject repoToSites(String text, String origin) throws Exception {
        JSONArray items = repoItems(text);
        if (items == null) throw new IOException("不是海阔规则合集");
        JSONArray sites = new JSONArray();
        int converted = 0;
        for (int i = 0; i < items.length() && converted < MAX_REPO_ITEMS; i++) {
            Object entry = items.opt(i);
            String url = null;
            String title = null;
            if (entry instanceof JSONObject) {
                JSONObject obj = (JSONObject) entry;
                url = optText(obj, "url");
                if (!isHttp(url)) url = optText(obj, "api");
                title = optText(obj, "title");
                if (title.isEmpty()) title = optText(obj, "name");
            } else if (entry instanceof String) {
                url = ((String) entry).trim();
            }
            if (url == null || !isHttp(url)) continue;
            if (title == null || title.trim().isEmpty()) title = defaultName(url);
            sites.put(site(resolve(origin, url), title.trim()));
            converted++;
        }
        if (converted == 0) throw new IOException("海阔规则合集中没有可用的规则地址");
        return new JSONObject().put("sites", sites);
    }

    // ---------------------------------------------------- 压缩规则解码

    /**
     * DRPY/hipy rules are frequently shipped as base64-encoded gzip payloads ({@code H4sI...}).
     * Returns the inflated rule text when the payload matches that shape; otherwise the input is
     * returned unchanged.
     */
    public static String decodePackedRule(String code) {
        if (code == null) return code;
        String compact = code.replaceAll("\\s+", "");
        if (compact.length() < 64 || compact.length() % 4 != 0) return code;
        if (!compact.matches("[A-Za-z0-9+/=]+")) return code;
        byte[] raw = base64Decode(compact);
        if (raw == null) return code;
        try {
            if (raw.length > 2 && (raw[0] & 0xff) == 0x1f && (raw[1] & 0xff) == 0x8b) {
                return new String(inflate(raw), StandardCharsets.UTF_8).trim();
            }
            // Plain base64 UTF-8 rules: only accept content that self-identifies as a rule.
            String decoded = new String(raw, StandardCharsets.UTF_8);
            String head = decoded.trim();
            if (head.startsWith("var rule") || head.startsWith("{") || head.startsWith("[")) {
                return decoded.trim();
            }
            return code;
        } catch (Exception ignored) {
            return code;
        }
    }

    // ------------------------------------------------------------- 内部

    private static JSONArray repoItems(String text) {
        if (text == null) return null;
        String trimmed = text.trim();
        if (trimmed.isEmpty() || trimmed.length() > 16 * 1024 * 1024) return null;
        if (trimmed.startsWith("{")) {
            try {
                JSONObject root = new JSONObject(trimmed);
                if (root.has("sites")) return null;
                for (String key : REPO_KEYS) {
                    JSONArray array = root.optJSONArray(key);
                    if (array != null && repoItemCount(array) > 0) return array;
                }
                return null;
            } catch (Exception ignored) {
                return null;
            }
        }
        if (!trimmed.startsWith("[")) return null;
        try {
            JSONArray array = new JSONArray(trimmed);
            if (isSiteArray(array)) return null;
            return array;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static int repoItemCount(JSONArray array) {
        int count = 0;
        for (int i = 0; i < array.length(); i++) {
            Object entry = array.opt(i);
            if (entry instanceof String && isHttp(((String) entry).trim())) count++;
            if (entry instanceof JSONObject && isHttp(optText((JSONObject) entry, "url"))) count++;
        }
        return count;
    }

    /** TVBox/NovaBox config arrays carry {@code api} members and are never treated as repos. */
    private static boolean isSiteArray(JSONArray array) {
        for (int i = 0; i < array.length(); i++) {
            JSONObject obj = array.optJSONObject(i);
            if (obj != null && isText(obj.opt("api"))) return true;
        }
        return false;
    }

    private static JSONObject site(String ruleAddress, String name) throws Exception {
        String address = ruleAddress == null ? "" : ruleAddress.trim();
        return new JSONObject()
                .put("key", "hiker_" + digest(address))
                .put("name", name == null || name.trim().isEmpty() ? defaultName(address) : name.trim())
                .put("type", 3)
                .put("api", "csp_Drpy")
                .put("searchable", 1)
                .put("quickSearch", 1)
                .put("filterable", 1)
                .put("ext", new JSONObject().put("_mm_entrySource", address));
    }

    private static String extractRuleTitle(String ruleText, String origin) {
        try {
            String trimmed = ruleText.trim();
            if (trimmed.startsWith("{")) {
                JSONObject rule = new JSONObject(trimmed);
                String title = optText(rule, "title");
                if (!title.isEmpty()) return title;
            }
            Matcher matcher =
                    Pattern.compile(
                                    "(?:var|let|const)?\\s*rule\\s*=\\s*\\{\\s*title\\s*:\\s*['\"]([^'\"]{1,60})['\"]")
                            .matcher(trimmed);
            if (matcher.find()) return matcher.group(1).trim();
        } catch (Exception ignored) {
        }
        return defaultName(origin);
    }

    private static String defaultName(String url) {
        String value = url == null ? "" : url.trim();
        if (value.isEmpty()) return "海阔源";
        try {
            URL parsed = new URL(value);
            String host = parsed.getHost();
            String path = parsed.getPath();
            if (path != null && path.endsWith(".js") && path.length() > 1) {
                int slash = path.lastIndexOf('/');
                String file = path.substring(slash + 1, path.length() - 3);
                if (!file.isEmpty()) return file;
            }
            if (host != null && !host.isEmpty()) return host;
        } catch (Exception ignored) {
        }
        return "海阔源";
    }

    private static String resolve(String origin, String target) {
        String value = target == null ? "" : target.trim();
        if (isHttp(value) || origin == null || origin.trim().isEmpty()) return value;
        if (value.startsWith("./")) value = value.substring(2);
        if (!value.startsWith("/") && !origin.endsWith("/")) {
            int slash = origin.lastIndexOf('/');
            if (slash >= 0 && slash > origin.indexOf("://")) origin = origin.substring(0, slash + 1);
            return origin + value;
        }
        try {
            return new URL(new URL(origin), value).toString();
        } catch (Exception ignored) {
            return value;
        }
    }

    private static boolean isHttp(String value) {
        if (value == null) return false;
        String lower = value.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    private static boolean isText(Object value) {
        return value instanceof String && !((String) value).trim().isEmpty();
    }

    private static String optText(JSONObject obj, String key) {
        Object value = obj == null ? null : obj.opt(key);
        return isText(value) ? ((String) value).trim() : "";
    }

    private static String digest(String value) {
        try {
            StringBuilder out = new StringBuilder();
            byte[] bytes =
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            for (int i = 0; i < 4; i++)
                out.append(String.format(Locale.US, "%02x", bytes[i] & 0xff));
            return out.toString();
        } catch (Exception ignored) {
            return Integer.toHexString(value.hashCode());
        }
    }

    private static byte[] base64Decode(String compact) {
        if (compact.length() % 4 != 0 || compact.isEmpty()) return null;
        byte[] out = new byte[compact.length() / 4 * 3];
        int buffer = 0;
        int bits = 0;
        int index = 0;
        for (int i = 0; i < compact.length(); i++) {
            char c = compact.charAt(i);
            if (c == '=') break;
            int value = base64Value(c);
            if (value < 0) return null;
            buffer = (buffer << 6) | value;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                if (index >= out.length) return null;
                out[index++] = (byte) ((buffer >> bits) & 0xff);
            }
        }
        byte[] exact = new byte[index];
        System.arraycopy(out, 0, exact, 0, index);
        return exact;
    }

    private static int base64Value(char c) {
        if (c >= 'A' && c <= 'Z') return c - 'A';
        if (c >= 'a' && c <= 'z') return c - 'a' + 26;
        if (c >= '0' && c <= '9') return c - '0' + 52;
        if (c == '+') return 62;
        if (c == '/') return 63;
        return -1;
    }

    private static byte[] inflate(byte[] gzipped) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(gzipped))) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }
}
