package com.zhongbai233.net_music_can_play_bili.client.audio;

/** 直达声的线性振幅，highGain 是经过总增益后高频额外保留的比例。 */
public record SpeakerTransmission(float gain, float highGain) {
    public static final SpeakerTransmission CLEAR = new SpeakerTransmission(1, 1);

    /** 在两个已采样的状态之间平滑改变音量和音色。 */
    SpeakerTransmission interpolate(SpeakerTransmission next, float amount) {
        return new SpeakerTransmission(gain + (next.gain - gain) * amount,
                highGain + (next.highGain - highGain) * amount);
    }
}
