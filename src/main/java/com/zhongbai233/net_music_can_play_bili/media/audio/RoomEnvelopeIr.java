package com.zhongbai233.net_music_can_play_bili.media.audio;

import java.util.Arrays;

/** 从三频能量和左右偏向的控制点生成尾音脉冲，在音频回调外执行。 */
final class RoomEnvelopeIr {
    /** 48 kHz 下的 20 毫秒升余弦淡入和淡出，可在所有脉冲之间复用。 */
    private static final int RAMP_FRAMES = 960;
    private static final double[] FADE_IN = fade(false);
    private static final double[] FADE_OUT = fade(true);

    private RoomEnvelopeIr() {}

    /** 最后一项是独立的对数总能量，形状与相对频段能量由其余控制点决定。 */
    static float[] synthesizeWithPredictedGain(float[] controls, float[] bandNoise) {
        if (controls.length != 41) throw new IllegalArgumentException("独立增益模型必须有 41 个控制点");
        double energy = Math.expm1(Math.clamp(controls[40], 0, 24)) * 1e-9 * 480;
        return synthesize(Arrays.copyOf(controls, 40), bandNoise, energy);
    }

    /**
     * 复用固定的分频噪声。实验的能量匹配由调用者提供，方便隔离尾音形状。
     * @return 48 kHz 左右声道交错的尾音脉冲
     */
    static float[] synthesize(float[] controls, float[] bandNoise, double totalEnergy) {
        return synthesize(controls, bandNoise, totalEnergy, 0);
    }

    /** 现场保留预测的绝对尾音能量，对异常响的尾音设置振幅上限。 */
    static float[] synthesizeLearned(float[] controls, float[] bandNoise) {
        return synthesize(controls, bandNoise, Double.POSITIVE_INFINITY, 1e-4);
    }

    /** 每个频段只裁掉低于剩余能量预算的末尾，并在开始裁剪后渐隐。 */
    static float[] synthesize(float[] controls, float[] bandNoise, double totalEnergy, double remainingFraction) {
        double[] centers = {.075, .125, .175, .24, .34, .50, .75, 1.10, 1.55, 2.075};
        if (controls.length != 4 * centers.length || bandNoise.length % 6 != 0) {
            throw new IllegalArgumentException("尾音控制点或噪声长度无效");
        }
        int frames = bandNoise.length / 6;
        int rate = 48_000;
        int bins = 235;
        int samplesPerBin = rate / 100;
        var profile = new double[bins][6];
        int previous = 0;
        for (int bin = 0; bin < bins; bin++) {
            double time = (bin + .5) / 100;
            while (previous < centers.length - 2 && time > centers[previous + 1]) previous++;
            double fraction = Math.clamp((time - centers[previous]) / (centers[previous + 1] - centers[previous]), 0, 1);
            double pan = Math.clamp(lerp(controls[3 * centers.length + previous],
                    controls[3 * centers.length + previous + 1], fraction), -.76, .76);
            for (int band = 0; band < 3; band++) {
                double left = Math.clamp(controls[3 * previous + band], 0, 16);
                double right = Math.clamp(controls[3 * (previous + 1) + band], 0, 16);
                double power = Math.expm1(lerp(left, right, fraction)) * 1e-9;
                profile[bin][band] = power * (1 - pan) / 2;
                profile[bin][3 + band] = power * (1 + pan) / 2;
            }
        }
        double measured = 0;
        int lateStart = (int) Math.round(.055 * rate);
        int release = remainingFraction > 0
                ? lastAudibleBin(profile, remainingFraction) * samplesPerBin : frames;
        frames = Math.min(frames, release + RAMP_FRAMES);
        var output = new float[frames * 2];
        int stop = Math.min(frames, samplesPerBin * bins - samplesPerBin / 2 + 1);
        // 同一 10 毫秒格内共享起点和斜率。仍逐样本插值能量后开方。
        int firstBin = (lateStart - samplesPerBin / 2) / samplesPerBin;
        for (int bin = firstBin; bin < bins; bin++) {
            int binStart = bin * samplesPerBin + samplesPerBin / 2;
            if (binStart >= stop) break;
            var from = profile[bin];
            var to = profile[Math.min(bins - 1, bin + 1)];
            double lowL = from[0], midL = from[1], highL = from[2];
            double lowR = from[3], midR = from[4], highR = from[5];
            double lowStepL = to[0] - lowL, midStepL = to[1] - midL, highStepL = to[2] - highL;
            double lowStepR = to[3] - lowR, midStepR = to[4] - midR, highStepR = to[5] - highR;
            int end = Math.min(stop, binStart + samplesPerBin);
            for (int frame = Math.max(lateStart, binStart); frame < end; frame++) {
                double fraction = (frame - binStart) / (double) samplesPerBin;
                double ramp = frame < lateStart + RAMP_FRAMES ? FADE_IN[frame - lateStart] : 1;
                if (frame >= release) ramp *= FADE_OUT[frame - release];
                int i = frame * 6;
                double left = bandNoise[i] * Math.sqrt(lowL + lowStepL * fraction)
                        + bandNoise[i + 1] * Math.sqrt(midL + midStepL * fraction)
                        + bandNoise[i + 2] * Math.sqrt(highL + highStepL * fraction);
                double right = bandNoise[i + 3] * Math.sqrt(lowR + lowStepR * fraction)
                        + bandNoise[i + 4] * Math.sqrt(midR + midStepR * fraction)
                        + bandNoise[i + 5] * Math.sqrt(highR + highStepR * fraction);
                left *= ramp;
                right *= ramp;
                output[frame * 2] = (float) left;
                output[frame * 2 + 1] = (float) right;
                measured += left * left;
                measured += right * right;
            }
        }
        if (measured == 0) return output;
        // 统一校准模型的能量量级后逐渐限幅，保留不同材质之间的湿声电平差。
        if (totalEnergy == Double.POSITIVE_INFINITY) totalEnergy = -.12 * Math.expm1(-measured / (64 * .12));
        float gain = (float) Math.sqrt(totalEnergy / measured);
        for (int i = 0; i < output.length; i++) output[i] *= gain;
        return output;
    }

    private static double[] fade(boolean outgoing) {
        var values = new double[RAMP_FRAMES];
        for (int i = 0; i < values.length; i++) {
            double value = .5 * Math.cos(Math.PI * i / RAMP_FRAMES);
            values[i] = outgoing ? .5 + value : .5 - value;
        }
        return values;
    }

    private static int lastAudibleBin(double[][] profile, double allowedFraction) {
        var totals = new double[3];
        var remaining = new double[3];
        for (int bin = 5; bin < profile.length; bin++) {
            double gate = bin == 5 ? 0 : bin == 6 ? .25 : 1;
            for (int band = 0; band < 3; band++) totals[band] += (profile[bin][band] + profile[bin][3 + band]) * gate;
        }
        for (int bin = profile.length - 1; bin >= 6; bin--) {
            double gate = bin == 6 ? .25 : 1;
            for (int band = 0; band < 3; band++) {
                remaining[band] += (profile[bin][band] + profile[bin][3 + band]) * gate;
                if (remaining[band] > totals[band] * allowedFraction) return bin + 1;
            }
        }
        return 6;
    }

    private static double lerp(double from, double to, double fraction) {
        return from + fraction * (to - from);
    }
}
