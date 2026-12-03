package com.zhongbai233.net_music_can_play_bili.media.direct;

import com.zhongbai233.net_music_can_play_bili.bili.BiliRequestHeaders;

import java.net.URI;
import java.util.Locale;

/**
 * 唱片的媒体标记。AUDIO 为普通音频文件，MP4_AUDIO 为仅含音频的 MP4，
 * VIDEO 同时含音频和画面，SILENT_VIDEO 只有画面。标记保存在 URI 片段里，
 * 客户端据此启动相应的解码器，发送 HTTP 请求时保留原始签名路径和查询串。
 */
public enum DirectMediaLink {
    AUDIO("audio"),
    MP4_AUDIO("mp4a"),
    VIDEO("av"),
    SILENT_VIDEO("video");

    // 为存入唱片的轨道标记和播放同步参数预留传输空间。
    public static final int MAX_INPUT_LENGTH = 8000;
    private static final String KEY = "ncpb_media=";
    private final String tag;

    DirectMediaLink(String tag) {
        this.tag = tag;
    }

    /** 返回可匿名读取的第三方直链，保留所有原始转义并去掉客户端片段。 */
    public static URI location(String value) {
        URI uri = recordingCandidate(value);
        return uri != null && fitsInputLimit(uri) ? uri : null;
    }

    /** 刻录入口先识别第三方地址，再提示过长的链接，避免落回上游的原样写入流程。 */
    public static URI recordingCandidate(String value) {
        if (value == null)
            return null;
        int hash = value.indexOf('#');
        String bare = (hash < 0 ? value : value.substring(0, hash)).strip();
        try {
            URI uri = URI.create(bare);
            if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null || uri.getRawUserInfo() != null || uri.getPort() == 0
                    || uri.getPort() > 65535 || BiliRequestHeaders.isBiliHost(uri))
                return null;
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            if (host.equals("b23.tv") || host.equals("bili2233.cn") || host.equals("biliapi.net")
                    || host.endsWith(".biliapi.net") || host.equals("biliapi.com") || host.endsWith(".biliapi.com"))
                return null;
            return uri;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public static boolean fitsInputLimit(URI uri) {
        return uri.toString().length() <= MAX_INPUT_LENGTH && uri.toASCIIString().length() <= MAX_INPUT_LENGTH;
    }

    /** 读出唱片类型，也识别附有播放同步片段的地址。 */
    public static DirectMediaLink kind(String value) {
        if (value == null)
            return null;
        int hash = value.indexOf('#');
        if (hash < 0 || !value.startsWith(KEY, hash + 1) || location(value) == null)
            return null;
        int end = value.indexOf('&', hash + 1);
        String name = value.substring(hash + 1 + KEY.length(), end < 0 ? value.length() : end);
        for (var kind : values())
            if (kind.tag.equals(name))
                return kind;
        return null;
    }

    /** 写入探测结果，播放参数单独附加。 */
    public String store(URI location) {
        return location.toASCIIString() + "#" + KEY + tag;
    }

    /** 视频轨可在投影仪和手持设备上显示。 */
    public boolean hasVideo() {
        return this == VIDEO || this == SILENT_VIDEO;
    }
}
