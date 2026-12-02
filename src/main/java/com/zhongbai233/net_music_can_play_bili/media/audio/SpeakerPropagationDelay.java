package com.zhongbai233.net_music_can_play_bili.media.audio;

/** 一台实体音箱的传播延迟线。直达、绕射和反射从同一份已延时的节目取样。 */
final class SpeakerPropagationDelay {
    private float[] ring = new float[1];
    private final float[] output;
    private final int rate, fadeLength;
    private long written, lastInputEnd = -1;
    private int delay = -1, wanted, from, fadeLeft;

    SpeakerPropagationDelay(int rate, int blockSize) {
        this.rate = rate;
        output = new float[blockSize];
        fadeLength = Math.max(1, rate / 200);
    }

    /** 先合并物理飞行时间与座位补偿，再按当前采样率取整。 */
    void setMicros(int flight, int compensation) {
        wanted = (int) Math.round((flight + (long) compensation) * rate / 1_000_000d);
        if (delay < 0) delay = wanted;
        if (wanted < ring.length) return;
        float[] larger = new float[Integer.highestOneBit(wanted) << 1];
        int oldMask = ring.length - 1;
        for (long i = Math.max(0, written - ring.length); i < written; i++)
            larger[(int) i & (larger.length - 1)] = ring[(int) i & oldMask];
        ring = larger;
    }

    boolean hasTail() {
        int remainingDelay = Math.max(wanted, fadeLeft > 0 ? Math.max(from, delay) : delay);
        return lastInputEnd >= 0 && written < lastInputEnd + remainingDelay;
    }

    /** 输入为空时只推出片尾尚在传播的声音。更换距离时两处读点短暂交叉渐变。 */
    float[] render(float[] input) {
        int mask = ring.length - 1;
        if (fadeLeft == 0 && wanted != delay) {
            from = delay;
            delay = wanted;
            fadeLeft = fadeLength;
        }
        if (input != null) lastInputEnd = written + output.length;
        for (int i = 0; i < output.length; i++) {
            int at = (int) written++;
            ring[at & mask] = input == null ? 0 : input[i];
            float sample = ring[(at - delay) & mask];
            if (fadeLeft > 0) {
                float old = ring[(at - from) & mask];
                sample += (old - sample) * (--fadeLeft / (float) fadeLength);
            }
            output[i] = sample;
        }
        if (input == null && !hasTail()) lastInputEnd = -1;
        return output;
    }
}
