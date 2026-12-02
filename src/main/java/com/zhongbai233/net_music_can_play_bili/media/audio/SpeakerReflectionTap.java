package com.zhongbai233.net_music_can_play_bili.media.audio;

import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerArrival;

/** 每条声路独立控制小数采样延迟、分频增益与过渡，读取所属实体音箱的共享采样历史。 */
final class SpeakerReflectionTap {
    private final int rate;
    private double delay, fromDelay;
    private float low, mid, high, fromLow, fromMid, fromHigh;
    private long transition = -1;
    private int rampSamples;
    private boolean firstTarget = true;
    private float[] lowSamples, bassSamples;

    SpeakerReflectionTap(SpeakerArrival path, int rate) {
        this.rate = rate;
        rampSamples = Math.max(1, rate / 20);
        fromDelay = delay = path.delaySeconds() * rate;
    }

    void move(SpeakerArrival path, float gain, long clockOffset, long next) {
        double d = path.delaySeconds() * rate - clockOffset;
        float l = path.lowGain() * gain, m = path.midGain() * gain, h = path.highGain() * gain;
        if (d == delay && l == low && m == mid && h == high) return;
        float t = blend(next);
        fromDelay += (delay - fromDelay) * t;
        fromHigh += (high - fromHigh) * t;
        fromMid += (mid - fromMid) * t;
        fromLow += (low - fromLow) * t;
        delay = d;
        low = l;
        mid = m;
        high = h;
        // 新分配的声路可能已读到下一个起音附近，短起音避免削掉第一下瞬态。
        rampSamples = Math.max(1, rate / (firstTarget ? 125 : 20));
        firstTarget = false;
        transition = next;
    }

    void align(long start) {
        if (transition < 0) transition = start;
    }

    private float blend(long sample) {
        return transition < 0 ? 0 : (float) Math.clamp((sample - transition) / (double) rampSamples, 0, 1);
    }

    long limit(SpeakerSampleHistory history, long next) {
        return history.end() + (long) Math.floor(blend(next) < 1 ? Math.min(delay, fromDelay) : delay);
    }

    void render(SpeakerSampleHistory history, long first, float[] output) {
        if (lowSamples == null || lowSamples.length != output.length) lowSamples = new float[output.length];
        float t = blend(first);
        float step = 1F / rampSamples;
        if (t < 1 && fromDelay != delay) {
            history.crossfadeBands(first, fromDelay, delay, t, step, output, lowSamples);
        } else {
            history.readBands(first, delay, output, lowSamples);
        }
        boolean threeBands = low != mid || t < 1 && fromLow != fromMid;
        if (threeBands) {
            if (bassSamples == null || bassSamples.length != output.length) bassSamples = new float[output.length];
            history.readBass(first, delay, fromDelay, t, step, bassSamples);
        }
        if (t >= 1) {
            for (int i = 0; i < output.length; i++) {
                output[i] = high * output[i] + (mid - high) * lowSamples[i];
                if (threeBands) output[i] += (low - mid) * bassSamples[i];
            }
            return;
        }
        for (int i = 0; i < output.length; i++) {
            float weight = Math.min(1F, t + i * step);
            float h = fromHigh + (high - fromHigh) * weight;
            float l = fromLow + (low - fromLow) * weight;
            float m = fromMid + (mid - fromMid) * weight;
            output[i] = h * output[i] + (m - h) * lowSamples[i];
            if (threeBands) output[i] += (l - m) * bassSamples[i];
        }
    }
}
