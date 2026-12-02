package com.zhongbai233.net_music_can_play_bili.media.audio;

import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerReflection;

/** 按实体音箱实际提交的媒体样本编号保存 PCM。首次读取分频时补算低通历史，供该箱的全部声路共用。 */
final class SpeakerSampleHistory {
    private final float[] samples;
    private final int mask;
    private final float cutoff;
    private final float bassCutoff;
    private float[] lowBand, bassBand;
    private float bassPass;
    private float lowPass;
    private long first;
    private long end = -1;

    SpeakerSampleHistory(int queuedSamples, int rate) {
        int required = queuedSamples + (int) Math.ceil(rate * SpeakerReflection.MAX_DISTANCE / SpeakerReflection.SOUND_SPEED) + 512;
        samples = new float[Integer.highestOneBit(required - 1) << 1];
        mask = samples.length - 1;
        bassCutoff = (float) -Math.expm1(-2 * Math.PI * 300 / rate);
        cutoff = (float) -Math.expm1(-2 * Math.PI * 1500 / rate);
    }

    void append(long start, float[] pcm) {
        if (start != end) {
            first = start;
            lowPass = bassPass = 0;
        }
        int index = (int) start;
        for (float sample : pcm) {
            float value = Math.clamp(sample, -1F, 1F);
            samples[index & mask] = value;
            if (lowBand != null) {
                lowPass += cutoff * (value - lowPass);
                lowBand[index & mask] = lowPass;
            }
            if (bassBand != null) {
                bassPass += bassCutoff * (value - bassPass);
                bassBand[index & mask] = bassPass;
            }
            index++;
        }
        end = start + pcm.length;
        first = Math.max(first, end - samples.length);
    }

    /** 首次请求时从仍在环内的干声恢复低通。尚未分配反射的音箱只保存干声。 */
    private void prepareLowBand() {
        if (lowBand != null) return;
        lowBand = new float[samples.length];
        for (long n = first; n < end; n++) {
            int index = (int) n & mask;
            lowPass += cutoff * (samples[index] - lowPass);
            lowBand[index] = lowPass;
        }
    }

    /** 对干声及其低通分量应用相同的小数采样延迟，跨环形边界时仍使用同一媒体编号。 */
    void readBands(long start, double delay, float[] dry, float[] low) {
        prepareLowBand();
        double position = start - delay;
        long index = (long) Math.floor(position);
        float fraction = (float) (position - index);
        if (index < first || index + dry.length >= end) {
            readBoundary(index, fraction, dry, low);
            return;
        }
        float previous = samples[(int) index & mask];
        float previousLow = lowBand[(int) index & mask];
        for (int i = 0; i < dry.length; i++) {
            int ring = (int) (++index) & mask;
            float following = samples[ring], followingLow = lowBand[ring];
            dry[i] = previous + fraction * (following - previous);
            low[i] = previousLow + fraction * (followingLow - previousLow);
            previous = following;
            previousLow = followingLow;
        }
    }

    /** 在一次遍历内交叉淡化两个小数延迟读点，两个频带使用相同权重。 */
    void crossfadeBands(long start, double fromDelay, double delay, float blend, float step, float[] dry, float[] low) {
        prepareLowBand();
        double oldPosition = start - fromDelay, newPosition = start - delay;
        long oldIndex = (long) Math.floor(oldPosition), newIndex = (long) Math.floor(newPosition);
        float oldFraction = (float) (oldPosition - oldIndex), newFraction = (float) (newPosition - newIndex);
        boolean inside = Math.min(oldIndex, newIndex) >= first && Math.max(oldIndex, newIndex) + dry.length < end;

        int oldStart = (int) oldIndex & mask, newStart = (int) newIndex & mask;
        if (inside && oldStart + dry.length <= mask && newStart + dry.length <= mask) {
            for (int i = 0; i < dry.length; i++) {
                float weight = Math.min(1F, blend + i * step);
                float dryFrom = interpolate(samples, oldStart + i, oldFraction);
                float dryTo = interpolate(samples, newStart + i, newFraction);
                float lowFrom = interpolate(lowBand, oldStart + i, oldFraction);
                float lowTo = interpolate(lowBand, newStart + i, newFraction);
                dry[i] = dryFrom + weight * (dryTo - dryFrom);
                low[i] = lowFrom + weight * (lowTo - lowFrom);
            }
            return;
        }
        float oldDry = sample(samples, oldIndex), newDry = sample(samples, newIndex);
        float oldLow = sample(lowBand, oldIndex), newLow = sample(lowBand, newIndex);
        for (int i = 0; i < dry.length; i++) {
            int oldRing = (int) ++oldIndex & mask, newRing = (int) ++newIndex & mask;
            boolean oldValid = inside || oldIndex >= first && oldIndex < end;
            boolean newValid = inside || newIndex >= first && newIndex < end;
            float nextOldDry = oldValid ? samples[oldRing] : 0, nextNewDry = newValid ? samples[newRing] : 0;
            float nextOldLow = oldValid ? lowBand[oldRing] : oldLow * (1 - cutoff);
            float nextNewLow = newValid ? lowBand[newRing] : newLow * (1 - cutoff);
            float dryFrom = oldDry + oldFraction * (nextOldDry - oldDry);
            float dryTo = newDry + newFraction * (nextNewDry - newDry);
            float lowFrom = oldLow + oldFraction * (nextOldLow - oldLow);
            float lowTo = newLow + newFraction * (nextNewLow - newLow);
            float weight = Math.min(1F, blend + i * step);
            dry[i] = dryFrom + weight * (dryTo - dryFrom);
            low[i] = lowFrom + weight * (lowTo - lowFrom);
            oldDry = nextOldDry;
            newDry = nextNewDry;
            oldLow = nextOldLow;
            newLow = nextNewLow;
        }
    }

    /** 仅三频段镜面路径请求 300 Hz 分量，绕射仍使用原来的 1.5 kHz 两频段。 */
    void readBass(long start, double delay, double fromDelay, float blend, float step, float[] output) {
        if (bassBand == null) {
            bassBand = new float[samples.length];
            for (long n = first; n < end; n++) {
                int ring = (int) n & mask;
                bassPass += bassCutoff * (samples[ring] - bassPass);
                bassBand[ring] = bassPass;
            }
        }
        double position = start - delay, oldPosition = start - fromDelay;
        long index = (long) Math.floor(position), old = (long) Math.floor(oldPosition);
        float fraction = (float) (position - index), oldFraction = (float) (oldPosition - old);
        boolean fading = blend < 1 && delay != fromDelay;
        int ring = (int) index & mask, oldRing = (int) old & mask;
        if (index >= first && index + output.length < end && ring + output.length <= mask
                && (!fading || old >= first && old + output.length < end && oldRing + output.length <= mask)) {
            if (fading) {
                for (int i = 0; i < output.length; i++) {
                    float previous = interpolate(bassBand, oldRing + i, oldFraction);
                    output[i] = previous + Math.min(1, blend + i * step) * (interpolate(bassBand, ring + i, fraction) - previous);
                }
            } else {
                for (int i = 0; i < output.length; i++) output[i] = interpolate(bassBand, ring + i, fraction);
            }
            return;
        }
        for (int i = 0; i < output.length; i++) {
            float a = sample(bassBand, index + i), b = sample(bassBand, index + i + 1);
            float value = a + fraction * (b - a);
            if (fading) {
                float c = sample(bassBand, old + i), d = sample(bassBand, old + i + 1);
                float previous = c + oldFraction * (d - c);
                value = previous + Math.min(1, blend + i * step) * (value - previous);
            }
            output[i] = value;
        }
    }

    private static float interpolate(float[] band, int index, float fraction) {
        return band[index] + fraction * (band[index + 1] - band[index]);
    }

    private float sample(float[] band, long index) {
        if (index < first || end <= first) return 0;
        if (index < end) return band[(int) index & mask];
        if (band == samples) return 0;
        float state = band == lowBand ? lowPass : bassPass, coefficient = band == lowBand ? cutoff : bassCutoff;
        return state * (float) Math.pow(1 - coefficient, index - end + 1);
    }

    /** 历史起点前填零。节目末端的干声归零后，低通分量继续按原滤波器的零输入响应衰减。 */
    private void readBoundary(long index, float fraction, float[] dry, float[] low) {
        float previous = sample(samples, index);
        float previousLow = sample(lowBand, index);
        for (int i = 0; i < dry.length; i++) {
            index++;
            boolean inside = index >= first && index < end;
            float following = inside ? samples[(int) index & mask] : 0;
            float followingLow = inside ? lowBand[(int) index & mask] : previousLow * (1 - cutoff);
            dry[i] = previous + fraction * (following - previous);
            low[i] = previousLow + fraction * (followingLow - previousLow);
            previous = following;
            previousLow = followingLow;
        }
    }

    long end() {
        return end;
    }
}
