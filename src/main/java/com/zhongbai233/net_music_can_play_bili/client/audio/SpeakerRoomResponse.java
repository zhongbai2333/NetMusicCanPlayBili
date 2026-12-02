package com.zhongbai233.net_music_can_play_bili.client.audio;

/** 听者所在空间的晚期响应，三个频带以衰减 60 分贝所需的秒数表示。 */
public record SpeakerRoomResponse(float lowSeconds, float midSeconds, float highSeconds, float predelay, float gain) {
    public static final SpeakerRoomResponse OPEN = new SpeakerRoomResponse(.1f, .1f, .1f, 0, 0);

    SpeakerRoomResponse toward(SpeakerRoomResponse next, float t) {
        float previous = 1 - t;
        return new SpeakerRoomResponse(previous * lowSeconds + t * next.lowSeconds,
                previous * midSeconds + t * next.midSeconds, previous * highSeconds + t * next.highSeconds,
                previous * predelay + t * next.predelay, previous * gain + t * next.gain);
    }
}
