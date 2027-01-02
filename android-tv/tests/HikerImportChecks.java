// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
import com.pilipala.hiker.HikerSources;
import java.io.ByteArrayOutputStream;
import java.util.zip.GZIPOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;

/** Pure-JVM checks for Hiker (海阔视界) source detection & conversion into DRPY sites. */
public final class HikerImportChecks {
    private static int passed = 0;
    private static int failed = 0;

    private HikerImportChecks() {}

    private static void check(boolean condition, String label) {
        if (condition) {
            passed++;
            System.out.println("PASS " + label);
        } else {
            failed++;
            System.out.println("FAIL " + label);
        }
    }

    private static String gzBase64(String content) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(bos)) {
            gz.write(content.getBytes("UTF-8"));
        }
        return java.util.Base64.getEncoder().encodeToString(bos.toByteArray());
    }

    public static void main(String[] args) throws Exception {
        // 1. Share token detection (with prose prefix, full-width ￥)
        String token =
                "海阔视界，首页合集￥home_rule_url￥https://example.com/rules/汇总.json 副本备用";
        check(HikerSources.isHikerToken(token), "isHikerToken detects token with prose prefix");
        check(
                "https://example.com/rules/汇总.json".equals(HikerSources.hikerTokenUrl(token)),
                "hikerTokenUrl extracts the URL");
        check(
                !HikerSources.isHikerToken("https://example.com/config.json"),
                "plain URLs are not tokens");

        JSONObject tokenSite = HikerSources.tokenSite("https://example.com/rules/a.js");
        check(
                "csp_Drpy".equals(tokenSite.optString("api")) && tokenSite.optInt("type") == 3,
                "tokenSite builds a csp_Drpy site");
        check(
                "https://example.com/rules/a.js"
                        .equals(
                                tokenSite.optJSONObject("ext").optString("_mm_entrySource")),
                "tokenSite carries the rule address in ext._mm_entrySource");

        // 2. Rule repository payload (array of {title,url}, mixed with unusable entries)
        String repo =
                "[{\"title\":\"玩偶\",\"url\":\"https://a.example.com/wan.js\"},"
                        + "{\"title\":\"坏条目\",\"url\":\"ftp://x\"},"
                        + "{\"name\":\"无协议\"},"
                        + "\"https://b.example.com/libvio.js\"]";
        check(HikerSources.isHikerRepoJson(repo), "isHikerRepoJson detects array repos");
        JSONObject converted = HikerSources.repoToSites(repo, "https://base.example.com/");
        JSONArray sites = converted.optJSONArray("sites");
        check(sites != null && sites.length() == 2, "repoToSites converts only usable entries");
        check(
                "玩偶".equals(sites.optJSONObject(0).optString("name"))
                        && "a.example.com"
                                .equals(
                                        new java.net.URL(
                                                        sites.optJSONObject(0)
                                                                .optJSONObject("ext")
                                                                .optString("_mm_entrySource"))
                                                .getHost()),
                "repoToSites keeps titles and absolute addresses");

        // 3. Repository payload nested under an object key
        String nested = "{\"rules\":[{\"title\":\"星辰\",\"url\":\"https://c.example.com/x.js\"}]}";
        check(HikerSources.isHikerRepoJson(nested), "object repos with a rules array are detected");
        check(
                HikerSources.repoToSites(nested, null).optJSONArray("sites").length() == 1,
                "nested repos convert");

        // 4. TVBox/NovaBox configs never classify as repos
        String config = "{\"sites\":[{\"key\":\"a\",\"name\":\"A\",\"type\":1,\"api\":\"x\"}]}";
        check(!HikerSources.isHikerRepoJson(config), "config payloads are not repos");
        String emptyRepos = "{\"rules\":[{\"title\":\"无链接\"}]}";
        check(!HikerSources.isHikerRepoJson(emptyRepos), "repos without URLs are rejected");

        // 5. Single rule JSON detection & wrapping
        JSONObject ruleJson =
                new JSONObject()
                        .put("title", "示例站")
                        .put("host", "https://demo.example.com")
                        .put("searchUrl", "/search?wd={wd}")
                        .put("class_parse", ".nav&&a");
        check(HikerSources.isHikerRuleJson(ruleJson), "isHikerRuleJson detects rule documents");
        check(
                !HikerSources.isHikerRuleJson(new JSONObject(config)),
                "configs are not rule documents");
        JSONObject ruleConfig =
                HikerSources.ruleJsonConfig(ruleJson.toString(), "https://demo.example.com/");
        JSONObject ruleSite = ruleConfig.optJSONArray("sites").optJSONObject(0);
        check(
                "csp_LocalRule.js".equals(ruleSite.optString("api")),
                "rule JSON wraps into csp_LocalRule.js");
        String wrapped = ruleSite.optJSONObject("ext").optString("_mm_entrySource");
        check(
                wrapped.startsWith("var rule = ") && wrapped.contains("示例站"),
                "rule JSON is wrapped as var rule");

        // 6. packed (base64+gzip) rule decoding
        String plain = "var rule = {title:'压缩站', host:'https://x.example.com'};";
        String packed = gzBase64(plain);
        check(
                plain.equals(HikerSources.decodePackedRule(packed)),
                "decodePackedRule inflates base64+gzip rules");
        check(
                plain.equals(HikerSources.decodePackedRule(plain)),
                "plain rules pass through unchanged");
        check(
                "https://example.com/rule.js".equals(
                        HikerSources.decodePackedRule("https://example.com/rule.js")),
                "URLs pass through unchanged");
        check(
                "garbage!".equals(HikerSources.decodePackedRule("garbage!")),
                "short garbage passes through unchanged");

        // 7. Search token negative forms
        check(
                !HikerSources.isHikerToken("首页频道￥home_rule￥{'title':'VIP'}"),
                "non home_rule_url tokens are ignored");

        System.out.println(
                failed == 0
                        ? "ALL PASS (" + passed + " hiker import checks)"
                        : "FAILED (" + failed + "/" + (passed + failed) + " hiker import checks)");
        if (failed > 0) System.exit(1);
    }
}
