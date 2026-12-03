package com.zhongbai233.net_music_can_play_bili.bili;

import com.zhongbai233.net_music_can_play_bili.media.direct.DirectMediaLink;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses direct, stored, and URL-embedded Bilibili video references without performing network I/O. */
public final class BiliVideoReferenceParser {
    private static final Pattern BV_FULL = Pattern.compile("^[Bb][Vv][0-9A-Za-z]{10}$");
    private static final Pattern AV_FULL = Pattern.compile("^av(\\d+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern BV_ANYWHERE = Pattern.compile("[Bb][Vv][0-9A-Za-z]{10}");
    private static final Pattern AV_ANYWHERE = Pattern.compile("(?:^|[^0-9A-Za-z])av(\\d+)(?:$|[^0-9A-Za-z])",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern STORED_SELECTION = Pattern.compile(
            "^((?:[Bb][Vv][0-9A-Za-z]{10}|av\\d+))(?:\\|p=(\\d+))?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern PAGE_PARAM = Pattern.compile("(?:^|[?&#|;])p=(\\d+)(?:$|[&#;])",
            Pattern.CASE_INSENSITIVE);

    private BiliVideoReferenceParser() {
    }

    static boolean isVideoId(String input) {
        if (input == null || input.isBlank()) {
            return false;
        }
        String raw = input.trim();
        return BV_FULL.matcher(raw).matches() || AV_FULL.matcher(raw).matches();
    }

    static BiliApiClient.VideoId extractVideoId(String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        String raw = input.trim();
        Matcher fullBv = BV_FULL.matcher(raw);
        if (fullBv.matches()) {
            return BiliApiClient.VideoId.bvid("BV" + raw.substring(2));
        }
        Matcher fullAv = AV_FULL.matcher(raw);
        return fullAv.matches() ? BiliApiClient.VideoId.aid(fullAv.group(1)) : null;
    }

    static BiliApiClient.VideoId extractVideoIdLenient(String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        String raw = input.trim();
        BiliApiClient.VideoSelection stored = parseStoredSelection(raw);
        if (stored != null) {
            return stored.videoId();
        }
        BiliApiClient.VideoId direct = extractVideoId(raw);
        if (direct != null) {
            return direct;
        }
        // 第三方签名路径可能碰巧含有 BV 或 av 字串，仍应按原 URL 审核与播放。
        if (DirectMediaLink.location(raw) != null) return null;
        Matcher bv = BV_ANYWHERE.matcher(raw);
        if (bv.find()) {
            String value = bv.group();
            return BiliApiClient.VideoId.bvid("BV" + value.substring(2));
        }
        Matcher av = AV_ANYWHERE.matcher(raw);
        return av.find() ? BiliApiClient.VideoId.aid(av.group(1)) : null;
    }

    static BiliApiClient.VideoSelection extractSelectionLenient(String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        String raw = input.trim();
        BiliApiClient.VideoSelection stored = parseStoredSelection(raw);
        if (stored != null) {
            return stored;
        }
        BiliApiClient.VideoId id = extractVideoIdLenient(raw);
        return id != null ? new BiliApiClient.VideoSelection(id, extractPage(raw, 1)) : null;
    }

    static BiliApiClient.VideoSelection parseStoredSelection(String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        Matcher matcher = STORED_SELECTION.matcher(input.trim());
        if (!matcher.matches()) {
            return null;
        }
        BiliApiClient.VideoId videoId = extractVideoId(matcher.group(1));
        if (videoId == null) {
            return null;
        }
        int page = matcher.group(2) == null || matcher.group(2).isBlank()
                ? 1
                : parsePositivePage(matcher.group(2), 1);
        return new BiliApiClient.VideoSelection(videoId, page);
    }

    static String formatStoredSelection(BiliApiClient.VideoId videoId, int page) {
        return videoId.asInputText() + "|p=" + Math.max(1, page);
    }

    static boolean looksLikeShortLink(String input) {
        return parseShortLinkUri(input) != null;
    }

    public static URI parseShortLinkUri(String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        try {
            String candidate = input.trim();
            if (startsWithOfficialShortLinkHost(candidate, "b23.tv/")
                    || startsWithOfficialShortLinkHost(candidate, "bili2233.cn/")) {
                candidate = "https://" + candidate;
            }
            URI uri = URI.create(candidate);
            if (uri.isOpaque() || !"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null) {
                return null;
            }
            int port = uri.getPort();
            if (port != -1 && port != 443) {
                return null;
            }
            String host = uri.getHost();
            if (host == null) {
                return null;
            }
            String lowerHost = host.toLowerCase(Locale.ROOT);
            if (!"b23.tv".equals(lowerHost) && !"bili2233.cn".equals(lowerHost)) {
                return null;
            }
            String path = uri.getRawPath();
            return path != null && path.length() > 1 ? uri : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static boolean startsWithOfficialShortLinkHost(String value, String hostAndSlash) {
        return value.length() > hostAndSlash.length()
                && value.regionMatches(true, 0, hostAndSlash, 0, hostAndSlash.length());
    }

    private static int extractPage(String input, int fallback) {
        int safeFallback = Math.max(1, fallback);
        Matcher matcher = PAGE_PARAM.matcher(input.trim());
        return matcher.find() ? parsePositivePage(matcher.group(1), safeFallback) : safeFallback;
    }

    private static int parsePositivePage(String page, int fallback) {
        try {
            return Math.max(1, Integer.parseInt(page));
        } catch (NumberFormatException ignored) {
            return Math.max(1, fallback);
        }
    }
}
