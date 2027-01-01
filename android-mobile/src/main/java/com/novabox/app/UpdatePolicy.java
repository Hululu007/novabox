// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.novabox.app;

import java.net.URI;

/** Public update metadata policy, also tested without Android. */
final class UpdatePolicy {
    static final long MAX_APK = 128L * 1024 * 1024;
    static final long SPACE_RESERVE_BYTES = 16L * 1024 * 1024;
    static final int LEGACY_FROZEN_VERSION_CODE = 50;
    /** Update metadata is self-hosted in this repository's {@code updates/} directory. */
    static final String FEED =
            "https://raw.githubusercontent.com/YangG93/novabox/main/updates/";
    /** Every APK is downloaded from this repository's GitHub Releases. */
    static final String RELEASES =
            "https://github.com/YangG93/novabox/releases/download/";
    /** Public accelerator that only proxies this repository's official URLs. */
    static final String MIRROR = "https://gh-proxy.com/";

    static String mirrorUrl(String official) {
        return MIRROR + official;
    }

    static boolean isMirrorUrl(String url) {
        return url != null && url.startsWith(MIRROR);
    }

    /** Strip the accelerator prefix so every URL is validated against the official source. */
    static String officialUrl(String url) {
        return isMirrorUrl(url) ? url.substring(MIRROR.length()) : url;
    }

    static String[] feeds(String channel) {
        if (!"stable".equals(channel) && !"preview".equals(channel))
            throw new IllegalArgumentException("channel");
        String official = FEED + channel + ".json";
        return new String[] {mirrorUrl(official), official};
    }

    static boolean isLegacyFeedUrl(String url) {
        if (url == null) return false;
        String official = officialUrl(url);
        return official.equals(FEED + "preview.json") || official.equals(FEED + "stable.json");
    }

    /**
     * Legacy root feeds ({@code preview.json} / {@code stable.json}) are frozen at v0.5.0
     * (versionCode 50). Modern platform clients must not silently fall back to them when dedicated
     * feeds fail transiently, otherwise a network error is misreported as "up to date".
     */
    static boolean shouldSkipLegacyFeed(String url, int installedCode) {
        return isLegacyFeedUrl(url) && installedCode > LEGACY_FROZEN_VERSION_CODE;
    }

    static String platform(boolean mobile) {
        return mobile ? "android-mobile" : "android-tv";
    }

    static boolean mobileEdition(String edition) {
        if ("mobile".equals(edition)) return true;
        if ("tv".equals(edition)) return false;
        throw new IllegalArgumentException("Unknown application edition");
    }

    static String[] feeds(String channel, boolean mobile) {
        return feeds(channel, mobile, false);
    }

    static String[] feeds(String channel, boolean mobile, boolean preferGithub) {
        if (!"stable".equals(channel) && !"preview".equals(channel))
            throw new IllegalArgumentException("channel");
        String name = platform(mobile) + "-ota" + ("preview".equals(channel) ? "-preview" : "");
        String official = FEED + name + ".json";
        String mirror = mirrorUrl(official);
        return preferGithub ? new String[] {official, mirror} : new String[] {mirror, official};
    }

    /** Order the two channels (mirror + official) according to the user's route preference. */
    static String[] reorderDownloads(String[] downloads, boolean preferGithub) {
        if (downloads == null || downloads.length < 2) return downloads;
        String mirror = null, official = null;
        for (String url : downloads) {
            if (isMirrorUrl(url)) mirror = url;
            else official = url;
        }
        if (mirror == null || official == null) return downloads;
        return preferGithub ? new String[] {official, mirror} : new String[] {mirror, official};
    }

    static boolean editionUrl(String url, String version, boolean mobile) {
        if (!apkUrl(url) || version == null) return false;
        String official = officialUrl(url);
        String platform = platform(mobile);
        String named = "NovaBox-" + version + "-" + platform + ".apk";
        String legacy = "NovaBox-" + version + (mobile ? "-mobile.apk" : "-preview.apk");
        for (String file : new String[] {named, legacy}) {
            for (String tag :
                    new String[] {
                        "v" + version,
                        "v" + version + "-preview",
                        platform + "-v" + version,
                        platform + "-v" + version + "-preview"
                    }) {
                if (official.equals(RELEASES + tag + "/" + file)) return true;
            }
        }
        return false;
    }

    /** Keep the release's actual tag; never swap editions while retrying a download. */
    static String[] downloads(String version, boolean mobile, String primary, String github) {
        if (!editionUrl(primary, version, mobile))
            throw new IllegalArgumentException("APK edition");
        String official = officialUrl(primary);
        if (github != null && !github.isEmpty()) {
            if (!editionUrl(github, version, mobile)
                    || !officialUrl(github).equals(official))
                throw new IllegalArgumentException("Invalid release download URL");
        }
        return new String[] {mirrorUrl(official), official};
    }

    static String[] downloads(String version) {
        return downloads(version, false);
    }

    static String[] downloads(String version, boolean mobile) {
        if (version == null
                || !version.matches("[0-9]+\\.[0-9]+\\.[0-9]+(?:-[a-zA-Z0-9.]+)?")
                || version.length() > 48) throw new IllegalArgumentException("version");
        String official =
                RELEASES
                        + "v"
                        + version
                        + "/NovaBox-"
                        + version
                        + "-"
                        + platform(mobile)
                        + ".apk";
        return new String[] {mirrorUrl(official), official};
    }

    static boolean apkUrl(String value) {
        try {
            URI u = new URI(officialUrl(value));
            return "https".equals(u.getScheme())
                    && u.getUserInfo() == null
                    && u.getPort() == -1
                    && u.getQuery() == null
                    && u.getFragment() == null
                    && "github.com".equals(u.getHost())
                    && u.getPath().startsWith("/YangG93/novabox/releases/download/")
                    && u.getPath().endsWith(".apk")
                    && !u.getPath().contains("..")
                    && u.getRawPath().equals(u.getPath());
        } catch (Exception e) {
            return false;
        }
    }

    static boolean transferUrl(String value) {
        boolean proxied = isMirrorUrl(value);
        try {
            URI u = new URI(officialUrl(value));
            String h = u.getHost();
            return "https".equals(u.getScheme())
                    && u.getUserInfo() == null
                    && u.getPort() == -1
                    && (!proxied || (u.getQuery() == null && u.getFragment() == null))
                    && ("raw.githubusercontent.com".equals(h)
                            || "github.com".equals(h)
                            || "release-assets.githubusercontent.com".equals(h)
                            || "objects.githubusercontent.com".equals(h));
        } catch (Exception e) {
            return false;
        }
    }

    static void validate(
            int code,
            String version,
            int minSdk,
            long size,
            String sha,
            String url,
            boolean preview,
            String channel) {
        validate(code, version, minSdk, size, sha, url, preview, channel, false);
    }

    static void validate(
            int code,
            String version,
            int minSdk,
            long size,
            String sha,
            String url,
            boolean preview,
            String channel,
            boolean mobile) {
        if (code <= 0
                || version == null
                || !version.matches("[0-9]+\\.[0-9]+\\.[0-9]+(?:-[a-zA-Z0-9.]+)?")
                || version.length() > 48
                || minSdk < 23
                || minSdk > 100
                || size < 1
                || size > MAX_APK
                || sha == null
                || !sha.matches("[a-f0-9]{64}")
                || !apkUrl(url)
                || !editionUrl(url, version, mobile)
                || (!"stable".equals(channel) && !"preview".equals(channel))
                || ("stable".equals(channel) && preview))
            throw new IllegalArgumentException("Invalid update metadata");
    }

    static boolean newer(int offered, int installed) {
        return offered > installed;
    }

    static long requiredFreeBytes(long totalSize, long existingValidBytes) {
        long clampedExisting = Math.max(0L, Math.min(Math.max(0L, totalSize), existingValidBytes));
        long remaining = Math.max(0L, totalSize - clampedExisting);
        return remaining + SPACE_RESERVE_BYTES;
    }

    static boolean hasEnoughSpace(long usableBytes, long totalSize, long existingValidBytes) {
        return usableBytes >= requiredFreeBytes(totalSize, existingValidBytes);
    }

    static long resumeOffset(long requested, int status, String range, long size)
            throws java.io.IOException {
        if (requested < 0 || requested >= size) throw new java.io.IOException("invalid offset");
        if (status == 200) return 0;
        if (status == 404) throw new java.io.IOException("http 404");
        if (status == 416) throw new java.io.IOException("http 416");
        if (status != 206 || requested == 0 || range == null)
            throw new java.io.IOException("invalid range response");
        java.util.regex.Matcher m =
                java.util.regex.Pattern.compile("bytes ([0-9]+)-([0-9]+)/([0-9]+)").matcher(range);
        try {
            if (!m.matches()
                    || Long.parseLong(m.group(1)) != requested
                    || Long.parseLong(m.group(2)) != size - 1
                    || Long.parseLong(m.group(3)) != size)
                throw new java.io.IOException("range mismatch");
        } catch (NumberFormatException e) {
            throw new java.io.IOException("range number", e);
        }
        return requested;
    }
}
