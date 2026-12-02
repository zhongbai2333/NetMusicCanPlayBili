package com.zhongbai233.net_music_can_play_bili.bili;

import java.util.List;

/** Stateless JOC channel mapping, level statistics, and bed-speaker layout calculations. */
final class DolbySpatialLayout {
    private DolbySpatialLayout() {
    }

    static float[] rmsByObject(float[][] pcm, int count) {
        float[] result = new float[count];
        if (pcm == null) {
            return result;
        }
        for (int object = 0; object < count && object < pcm.length; object++) {
            double sum = 0.0;
            for (float sample : pcm[object]) {
                sum += sample * sample;
            }
            result[object] = pcm[object].length == 0 ? 0f : (float) Math.sqrt(sum / pcm[object].length);
        }
        return result;
    }

    static float[] peakByObject(float[][] pcm, int count) {
        float[] result = new float[count];
        if (pcm == null) {
            return result;
        }
        for (int object = 0; object < count && object < pcm.length; object++) {
            float peak = 0f;
            for (float sample : pcm[object]) {
                peak = Math.max(peak, Math.abs(sample));
            }
            result[object] = peak;
        }
        return result;
    }

    static int countActiveObjects(float[] rms) {
        int active = 0;
        for (float value : rms) {
            if (value > 1.0e-5f) {
                active++;
            }
        }
        return active;
    }

    static float max(float[] values) {
        float max = 0f;
        for (float value : values) {
            max = Math.max(max, value);
        }
        return max;
    }

    static float[][] computeBedPositions(int channelCount, float radius) {
        if (channelCount == 6) {
            return compute5Point1Positions(radius);
        }
        if (channelCount == 8) {
            return compute7Point1Positions(radius);
        }
        float[][] positions = new float[channelCount][3];
        double step = 2 * Math.PI / channelCount;
        double start = 0;
        if (channelCount == 2) {
            step = Math.PI / 3;
            start = -Math.PI / 6;
        }
        for (int channel = 0; channel < channelCount; channel++) {
            double angle = start + channel * step;
            positions[channel][0] = (float) (Math.sin(angle) * radius);
            positions[channel][2] = (float) (Math.cos(angle) * radius);
        }
        return positions;
    }

    static String[] bedChannelNames(int channels) {
        return switch (channels) {
            case 6 -> new String[] { "FL", "FR", "FC", "LFE", "SL", "SR" };
            case 8 -> new String[] { "FL", "FR", "FC", "LFE", "BL", "BR", "SL", "SR" };
            default -> null;
        };
    }

    /** 按音箱界面的声位编号给出坐标，输入声床仍保留解码顺序。缺少的声床位置和四个高度声位按同一半径补齐。 */
    static float[][] computeRelayPositions(float[][] beds, float radius) {
        float[][] surround = beds.length == 8 ? beds : compute7Point1Positions(radius);
        float half = radius / 2;
        float up = (float) (radius / Math.sqrt(2.0));
        return new float[][] {
                surround[0], surround[1], surround[2], surround[3],
                beds.length == 6 ? beds[4] : surround[6], beds.length == 6 ? beds[5] : surround[7],
                surround[4], surround[5], {-half, up, half}, {half, up, half},
                {-half, up, -half}, {half, up, -half}
        };
    }

    /** 从开启融合的音箱中选取与输入声床或对象坐标最近的一台。 */
    static int nearestRelayIndex(float[] source, float[][] relayPositions, List<SpeakerAudioRelay> targets) {
        int best = -1;
        float nearest = Float.POSITIVE_INFINITY;
        for (int i = 0; i < targets.size(); i++) {
            int channel = targets.get(i).getChannelIndex();
            if (channel < 0 || channel >= relayPositions.length) continue;
            float[] target = relayPositions[channel];
            float dx = source[0] - target[0], dy = source[1] - target[1], dz = source[2] - target[2];
            float distanceSquared = dx * dx + dy * dy + dz * dz;
            if (distanceSquared < nearest) {
                nearest = distanceSquared;
                best = i;
            }
        }
        return best;
    }

    static int centerChannelIndex(int channels) {
        return channels == 6 || channels == 8 ? 2 : 0;
    }

    static int[] channelMapForJoc(int pcmChannels, int jocChannels) {
        if (pcmChannels >= 6 && jocChannels == 5) {
            return new int[] { 0, 2, 1, 4, 5 };
        }
        if (pcmChannels >= 8 && jocChannels == 7) {
            return new int[] { 0, 2, 1, 6, 7, 4, 5 };
        }
        int channels = Math.min(pcmChannels, jocChannels);
        int[] map = new int[channels];
        for (int channel = 0; channel < channels; channel++) {
            map[channel] = channel;
        }
        return map;
    }

    private static float[][] compute5Point1Positions(float radius) {
        float[][] positions = new float[6][3];
        double[] angles = { -Math.PI / 6, Math.PI / 6, 0, 0, -Math.PI * 11 / 18, Math.PI * 11 / 18 };
        for (int channel = 0; channel < positions.length; channel++) {
            positions[channel][0] = (float) (Math.sin(angles[channel]) * radius);
            positions[channel][2] = (float) (Math.cos(angles[channel]) * radius);
        }
        positions[3] = new float[3];
        return positions;
    }

    private static float[][] compute7Point1Positions(float radius) {
        float[][] positions = new float[8][3];
        double[] angles = {
                -Math.PI / 6, Math.PI / 6, 0, 0,
                -Math.PI * 5 / 6, Math.PI * 5 / 6, -Math.PI / 2, Math.PI / 2
        };
        for (int channel = 0; channel < positions.length; channel++) {
            positions[channel][0] = (float) (Math.sin(angles[channel]) * radius);
            positions[channel][2] = (float) (Math.cos(angles[channel]) * radius);
        }
        positions[3] = new float[3];
        return positions;
    }
}
