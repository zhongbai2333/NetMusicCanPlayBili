package com.zhongbai233.net_music_can_play_bili.bili;

/** 在即将播放的单声道 PCM 上测量三个频带。立即接住起音，用媒体时间释放包络。 */
final class SpeakerSignalLevel {
    private int rate;
    private float coefficient, bassCoefficient, filter, bassFilter, low, mid, high;

    void observe(float[] pcm, int sampleRate) {
        if (rate != sampleRate) {
            reset();
            rate = sampleRate;
            bassCoefficient = (float) -Math.expm1(-2 * Math.PI * 300 / rate);
            coefficient = (float) -Math.expm1(-2 * Math.PI * 1500 / rate);
        }
        double lowPower = 0, midPower = 0, highPower = 0;
        float lp = filter, bass = bassFilter, lowPeak = 0, midPeak = 0, highPeak = 0;
        for (float sample : pcm) {
            lp += coefficient * (sample - lp);
            float hp = sample - lp;
            bass += bassCoefficient * (sample - bass);
            float middle = lp - bass;
            lowPower += bass * bass;
            midPower += middle * middle;
            midPeak = Math.max(midPeak, Math.abs(middle));
            highPower += hp * hp;
            lowPeak = Math.max(lowPeak, Math.abs(bass));
            highPeak = Math.max(highPeak, Math.abs(hp));
        }
        filter = lp;
        bassFilter = bass;
        float decay = (float) Math.exp(-pcm.length / (.2 * rate));
        low = Math.max(low * decay, Math.max((float) Math.sqrt(lowPower / pcm.length), .25f * lowPeak));
        mid = Math.max(mid * decay, Math.max((float) Math.sqrt(midPower / pcm.length), .25f * midPeak));
        high = Math.max(high * decay, Math.max((float) Math.sqrt(highPower / pcm.length), .25f * highPeak));
    }

    float weight(float lowGain, float highGain) {
        return weight(lowGain, lowGain, highGain);
    }

    float weight(float lowGain, float midGain, float highGain) {
        // 极小的底值让无声预滚仍能预热几条路径。
        return (low + .0001f) * lowGain + mid * midGain + (high + .0001f) * highGain;
    }

    void reset() {
        filter = bassFilter = low = mid = high = 0;
    }
}
