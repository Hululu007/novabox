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

    /**
     * 海阔原生规则口令：￥home_rule_v2￥base64://@标题@base64。规则体以 base64 承载，一份口令
     * 自带标题，无需再联网取。
     */
    private static final Pattern TOKEN_V2 =
            Pattern.compile(
                    "[￥＄]\\s*home_rule_v2\\s*[￥＄]\\s*base64://@([^@￥＄]{1,80})@([A-Za-z0-9+/=]+)");

    /** Rule document markers; a rule JSON needs the title plus at least one structural field. */
    private static final String[] RULE_MARKERS = {
        "host", "url", "homeUrl", "searchUrl", "class_parse", "class_name", "一级", "二级",
        "搜索", "预处理", "推荐", "lazy", "play_parse", "double", "filterable", "filter_url",
        // 海阔原生规则用这些字段描述布局与取数，DRPY 规则没有。
        "find_rule", "searchFind", "detail_find_rule", "sdetail_find_rule", "col_type",
        "detail_col_type", "pages", "preRule"
    };

    /**
     * 海阔原生规则的专属字段。出现其中任意一个即可判定为原生规则，与 DRPY 规则区分开。
     */
    private static final String[] HIKER_NATIVE_MARKERS = {
        "find_rule", "searchFind", "detail_find_rule", "sdetail_find_rule", "col_type",
        "detail_col_type", "sdetail_col_type", "preRule"
    };

    /** Keys that may hold a rule repository list inside a JSON object. */
    private static final String[] REPO_KEYS = {"rules", "list", "data"};

    /** Maximum rules converted from one repository payload. */
    private static final int MAX_REPO_ITEMS = 300;

    /** 海阔云剪贴板：{@code 云6oooole/xxxxxx/<id>} 分享路径。 */
    private static final Pattern CLOUD_PATH =
            Pattern.compile("云6?ooo+le/[A-Za-z0-9_]+/([A-Za-z0-9_-]{4,64})");

    /** 云剪贴板内容接口。 */
    private static final String CLOUD_ENDPOINT = "https://pasteme.tyrantg.com/api/getContent/";

    /** 云剪贴板站点首页，作为取数来源的 Referer。 */
    private static final String CLOUD_REFERER = "https://pasteme.tyrantg.com/";

    // ---------------------------------------------------------------- 口令

    /** True when the text contains a {@code ￥home_rule_url￥<url>} share token. */
    public static boolean isHikerToken(String text) {
        return hikerTokenUrl(text) != null;
    }

    /** True when the text contains a {@code ￥home_rule_v2￥base64://@title@<base64>} token. */
    public static boolean isHikerV2Token(String text) {
        return hikerV2Rule(text) != null;
    }

    /**
     * Extracts the rule document carried by a {@code home_rule_v2} token, or null.
     *
     * <p>The token shape is {@code base64://@title@<base64>}; the payload decodes to the Hiker
     * native rule JSON. A token whose payload is not a usable rule is rejected so the caller can
     * fall back to the other import paths.
     */
    public static JSONObject hikerV2Rule(String text) {
        if (text == null) return null;
        Matcher matcher = TOKEN_V2.matcher(text);
        while (matcher.find()) {
            byte[] raw = base64Decode(matcher.group(2).trim());
            if (raw == null || raw.length == 0) continue;
            try {
                JSONObject rule = new JSONObject(new String(raw, StandardCharsets.UTF_8));
                if (isHikerNativeRule(rule)) return rule;
            } catch (Exception ignored) {
            }
        }
        return null;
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

    /**
     * True when the JSON object is a Hiker native rule document.
     *
     * <p>A native rule describes its own layout ({@code col_type}) and its own data entry points
     * ({@code find_rule} / {@code searchFind} / {@code detail_find_rule}); a DRPY rule never carries
     * those fields. The title is required so the imported site can be named.
     */
    public static boolean isHikerNativeRule(JSONObject root) {
        if (root == null || root.has("sites") || root.has("lives")) return false;
        if (!isText(root.opt("title"))) return false;
        for (String key : HIKER_NATIVE_MARKERS) {
            Object value = root.opt(key);
            if (value instanceof String && !((String) value).trim().isEmpty()) return true;
            if (value instanceof JSONArray && ((JSONArray) value).length() > 0) return true;
        }
        return false;
    }

    /**
     * True when the JSON text is a Hiker native rule document.
     *
     * <p>Parsing never throws: malformed payloads simply do not qualify.
     */
    public static boolean isHikerNativeRuleText(String text) {
        if (text == null) return false;
        String trimmed = text.trim();
        if (trimmed.isEmpty() || trimmed.length() > 16 * 1024 * 1024) return false;
        if (!trimmed.startsWith("{")) return false;
        try {
            return isHikerNativeRule(new JSONObject(trimmed));
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * Converts a Hiker native rule document into a DRPY rule script.
     *
     * <p>The script keeps the native rule as a JSON string in {@code _hikerJson} and installs the
     * Hiker host runtime from {@code 预处理}, which the DRPY core evaluates before the first call.
     * The runtime then maps the native {@code col_type} layout onto the DRPY home/category/detail
     * contract.
     */
    public static String nativeRuleToDrpy(String nativeRuleJson) throws Exception {
        JSONObject rule = new JSONObject(nativeRuleJson);
        String title = optText(rule, "title");
        if (title.isEmpty()) title = "海阔源";
        String payload = rule.toString();
        // The rule body is embedded as a JSON string literal; escape it so the generated script
        // stays a single well-formed statement.
        StringBuilder out = new StringBuilder();
        out.append("var rule = {");
        out.append("title:").append(quote(title)).append(",");
        out.append("type:3,");
        out.append("api:\"csp_Drpy\",");
        out.append("host:\"\",");
        out.append("searchable:2,");
        out.append("quickSearch:1,");
        out.append("filterable:0,");
        out.append("timeout:20000,");
        out.append("预处理:\"js:rule._install();\",");
        out.append("_install:function(){__hiker.install(rule);},");
        out.append("_hikerJson:").append(quote(payload));
        out.append("};");
        return out.toString();
    }

    /** Builds a one-site config for a Hiker native rule document. */
    public static JSONObject nativeRuleConfig(String nativeRuleJson) throws Exception {
        JSONObject site =
                site(nativeRuleToDrpy(nativeRuleJson), nativeRuleTitle(nativeRuleJson))
                        .put("api", "csp_Drpy");
        return new JSONObject().put("sites", new JSONArray().put(site));
    }

    // ------------------------------------------------------------ 云剪贴板

    /**
     * Extracts the share id from a 海阔云剪贴板 path ({@code 云6oooole/xxxxxx/<id>}), or null.
     *
     * <p>The path is the identifier the sharing dialog shows; it carries no rule content itself.
     */
    public static String cloudShareId(String text) {
        if (text == null) return null;
        Matcher matcher = CLOUD_PATH.matcher(text);
        if (matcher.find()) return matcher.group(1);
        return null;
    }

    /** True when the text carries a 海阔云剪贴板 share path. */
    public static boolean isCloudShare(String text) {
        return cloudShareId(text) != null;
    }

    /**
     * True when the text is any 海阔 payload this class understands: a share token, a native rule
     * token, a 云剪贴板 path, a native rule document, or a rule repository payload.
     *
     * <p>Used by the import entry points to decide whether a pasted snippet carries a 海阔 source
     * rather than a plain configuration address.
     */
    public static boolean isHikerPayload(String text) {
        if (text == null) return false;
        String trimmed = text.trim();
        if (trimmed.isEmpty() || trimmed.length() > 16 * 1024 * 1024) return false;
        if (isHikerToken(trimmed) || isHikerV2Token(trimmed) || isCloudShare(trimmed)) return true;
        if (isHikerNativeRuleText(trimmed)) return true;
        return isHikerRepoJson(trimmed);
    }

    /**
     * Stable origin for a 海阔 payload, used to key the source in the subscription library.
     *
     * <p>A share token points at a rule address and a 云剪贴板 path has a stable clipboard
     * address, so both keep a refreshable HTTP origin. Native rule documents and rule
     * repositories carry no address and fall back to a digest of their own content.
     */
    public static String payloadOrigin(String text) {
        if (text == null) return "";
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return "";
        String ruleUrl = hikerTokenUrl(trimmed);
        if (ruleUrl != null && !ruleUrl.isEmpty()) return ruleUrl;
        String shareId = cloudShareId(trimmed);
        if (shareId != null && !shareId.isEmpty()) return CLOUD_ENDPOINT + shareId;
        return "hiker://" + digest(trimmed);
    }

    /**
     * Fetches the shared payload behind a 云剪贴板 id.
     *
     * <p>The endpoint answers with a JSON envelope whose {@code data} member holds the shared text
     * — for a Hiker source that text is the {@code home_rule_v2} token. Returns null when the
     * endpoint is unreachable or answers with an unexpected envelope.
     */
    public static String cloudContent(String id, java.util.Map<String, String> headers)
            throws Exception {
        if (id == null || id.trim().isEmpty()) return null;
        String url = CLOUD_ENDPOINT + id.trim();
        java.util.Map<String, String> requestHeaders = new java.util.LinkedHashMap<>();
        if (headers != null) requestHeaders.putAll(headers);
        requestHeaders.put("Referer", CLOUD_REFERER);
        requestHeaders.put("Accept", "application/json");
        String body = fetch(url, requestHeaders);
        if (body == null || body.trim().isEmpty()) return null;
        JSONObject root = new JSONObject(body);
        if (root.optInt("return_code", 0) != 0) return null;
        Object data = root.opt("data");
        if (data instanceof String) {
            String text = ((String) data).trim();
            return text.isEmpty() ? null : text;
        }
        return null;
    }

    /**
     * Converts a 云剪贴板 payload into a one-site config.
     *
     * <p>The shared text is either a {@code home_rule_v2} token or a native rule document; both
     * become the same DRPY site.
     */
    public static JSONObject cloudToConfig(String sharedText) throws Exception {
        JSONObject nativeRule = hikerV2Rule(sharedText);
        if (nativeRule != null) return nativeRuleConfig(nativeRule.toString());
        if (isHikerNativeRuleText(sharedText)) {
            JSONObject rule = new JSONObject(sharedText.trim());
            return nativeRuleConfig(rule.toString());
        }
        // A plain share token still points at a rule address.
        String url = hikerTokenUrl(sharedText);
        if (url != null) {
            JSONObject tokenSite = tokenSite(url);
            return new JSONObject().put("sites", new JSONArray().put(tokenSite));
        }
        throw new IOException("云剪贴板内容不是可用的海阔规则");
    }

    /**
     * Converts any 海阔 payload into a NovaBox config document.
     *
     * <p>Accepts every shape this class recognises: a share token ({@code ￥home_rule_url￥<url>}), a
     * native rule token ({@code ￥home_rule_v2￥base64://@title@base64}), a 云剪贴板 path
     * ({@code 云6oooole/xxxxxx/<id>}), a native rule document, and a rule repository payload. The
     * result is a {@code {"sites":[...]}} document the ordinary config parser accepts.
     *
     * @throws IOException when the payload carries no usable 海阔 rule.
     */
    public static String hikerPayloadToConfig(String payload) throws Exception {
        if (payload == null) throw new IOException("海阔源内容为空");
        String text = payload.trim();
        if (text.isEmpty()) throw new IOException("海阔源内容为空");
        // A 云剪贴板 path has to be resolved first: it carries an id, not the rule itself.
        if (isCloudShare(text)) {
            String shared = cloudContent(cloudShareId(text), null);
            if (shared == null) throw new IOException("云剪贴板内容读取失败");
            return cloudToConfig(shared).toString();
        }
        JSONObject nativeRule = hikerV2Rule(text);
        if (nativeRule != null) return nativeRuleConfig(nativeRule.toString()).toString();
        if (isHikerNativeRuleText(text)) return nativeRuleConfig(text.trim()).toString();
        String ruleUrl = hikerTokenUrl(text);
        if (ruleUrl != null) {
            JSONObject tokenSite = tokenSite(ruleUrl);
            return new JSONObject().put("sites", new JSONArray().put(tokenSite)).toString();
        }
        if (isHikerRepoJson(text)) return repoToSites(text, "").toString();
        throw new IOException("无法识别的海阔源内容");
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

    /** Title of a Hiker native rule document, or a generic fallback. */
    private static String nativeRuleTitle(String nativeRuleJson) {
        try {
            String title = optText(new JSONObject(nativeRuleJson), "title");
            if (!title.isEmpty()) return title;
        } catch (Exception ignored) {
        }
        return "海阔源";
    }

    /** Renders a JavaScript string literal, escaping every character that would break out of it. */
    private static String quote(String value) {
        StringBuilder out = new StringBuilder(value.length() + 8);
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"':
                    out.append("\\\"");
                    break;
                case '\\':
                    out.append("\\\\");
                    break;
                case '\n':
                    out.append("\\n");
                    break;
                case '\r':
                    out.append("\\r");
                    break;
                case '\t':
                    out.append("\\t");
                    break;
                case '\b':
                    out.append("\\b");
                    break;
                case '\f':
                    out.append("\\f");
                    break;
                case '<':
                    out.append("\\u003c");
                    break;
                case '>':
                    out.append("\\u003e");
                    break;
                case '&':
                    out.append("\\u0026");
                    break;
                default:
                    // Line and paragraph separators are valid in JSON but break a JS literal.
                    if (c == 0x2028) {
                        out.append("\\u2028");
                    } else if (c == 0x2029) {
                        out.append("\\u2029");
                    } else if (c < 0x20) {
                        out.append(String.format(Locale.US, "\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
            }
        }
        out.append('"');
        return out.toString();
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

    /** Reads a URL into a UTF-8 string; returns null when the endpoint is unusable. */
    private static String fetch(String url, java.util.Map<String, String> headers) {
        java.net.HttpURLConnection connection = null;
        try {
            connection = (java.net.HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(15000);
            connection.setRequestMethod("GET");
            connection.setInstanceFollowRedirects(true);
            if (headers != null) {
                for (java.util.Map.Entry<String, String> entry : headers.entrySet()) {
                    if (entry.getKey() == null || entry.getValue() == null) continue;
                    connection.setRequestProperty(entry.getKey(), entry.getValue());
                }
            }
            java.io.InputStream input = connection.getInputStream();
            try {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) != -1) out.write(buffer, 0, read);
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            } finally {
                input.close();
            }
        } catch (Exception ignored) {
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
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
