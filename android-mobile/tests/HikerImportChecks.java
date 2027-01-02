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

        // 8. 海阔原生规则口令：￥home_rule_v2￥base64://@标题@base64
        String nativeRuleJson =
                "{\"title\":\"小苹果APP\",\"host\":\"https://demo.example.com\","
                        + "\"find_rule\":\"js:$.require('./home.js')\","
                        + "\"col_type\":\"text_1_1#标题#url\","
                        + "\"pages\":\"{\\\"home\\\":{\\\"title\\\":\\\"首页\\\"}}\"}";
        String nativeB64 =
                java.util.Base64.getEncoder().encodeToString(nativeRuleJson.getBytes("UTF-8"));
        String v2Token = "小程序：小苹果APP\n￥home_rule_v2￥base64://@小苹果APP@" + nativeB64;
        check(HikerSources.isHikerV2Token(v2Token), "isHikerV2Token detects a home_rule_v2 token");
        JSONObject v2Rule = HikerSources.hikerV2Rule(v2Token);
        check(
                v2Rule != null && "小苹果APP".equals(v2Rule.optString("title")),
                "hikerV2Rule decodes the native rule carried by the token");
        check(
                !HikerSources.isHikerV2Token("https://example.com/rule.js"),
                "plain URLs are not v2 tokens");
        check(
                !HikerSources.isHikerV2Token("￥home_rule_url￥https://example.com/rule.js"),
                "url tokens are not v2 tokens");

        // 9. 海阔原生规则判定（与 DRPY 规则区分）
        check(
                HikerSources.isHikerNativeRule(new JSONObject(nativeRuleJson)),
                "isHikerNativeRule detects native rule documents");
        check(
                HikerSources.isHikerNativeRuleText(nativeRuleJson),
                "isHikerNativeRuleText detects native rule text");
        check(
                !HikerSources.isHikerNativeRuleText(config),
                "TVBox configs are not native rules");
        check(
                !HikerSources.isHikerNativeRuleText(
                        "{\"title\":\"DRPY站\",\"host\":\"https://x\",\"class_parse\":\".a&&b\"}"),
                "DRPY rules are not native rules");

        // 10. 原生规则 → DRPY 脚本
        String drpyScript = HikerSources.nativeRuleToDrpy(nativeRuleJson);
        check(
                drpyScript.startsWith("var rule = {"),
                "nativeRuleToDrpy emits a DRPY rule script");
        check(
                drpyScript.contains("_hikerJson") && drpyScript.contains("预处理"),
                "nativeRuleToDrpy carries the native rule and installs the host runtime");
        check(
                drpyScript.contains("js:rule._install();"),
                "nativeRuleToDrpy wires the pre-processor hook");
        JSONObject nativeConfig = HikerSources.nativeRuleConfig(nativeRuleJson);
        JSONObject nativeSite = nativeConfig.optJSONArray("sites").optJSONObject(0);
        check(
                "csp_Drpy".equals(nativeSite.optString("api")),
                "nativeRuleConfig builds a csp_Drpy site");
        check(
                "小苹果APP".equals(nativeSite.optString("name")),
                "nativeRuleConfig keeps the native rule title");

        // 11. 海阔云剪贴板分享路径
        String cloudPath = "云6oooole/xxxxxx/qujsawcxzuufirdl\n小程序：小苹果APP";
        check(HikerSources.isCloudShare(cloudPath), "isCloudShare detects a 云剪贴板 path");
        check(
                "qujsawcxzuufirdl".equals(HikerSources.cloudShareId(cloudPath)),
                "cloudShareId extracts the share id");
        check(
                !HikerSources.isCloudShare("https://example.com/rule.js"),
                "plain URLs are not cloud shares");

        // 12. 云剪贴板内容 → 配置（直接喂口令，不联网）
        JSONObject cloudConfig = HikerSources.cloudToConfig(v2Token);
        check(
                "csp_Drpy".equals(
                        cloudConfig.optJSONArray("sites").optJSONObject(0).optString("api")),
                "cloudToConfig turns a shared v2 token into a DRPY site");

        System.out.println(
                failed == 0
                        ? "ALL PASS (" + passed + " hiker import checks)"
                        : "FAILED (" + failed + "/" + (passed + failed) + " hiker import checks)");
        if (failed > 0) System.exit(1);
    }
}
