package com.zhongbai233.net_music_can_play_bili.bili;

/** 为一台音箱合成立体声或单声道节目的低音。二阶巴特沃斯低通的历史跨解码块保留。 */
final class SpeakerBassFilter {
    private int sampleRate;
    private double b0, a1, a2;
    private double delay1, delay2;

    /** 在原数组上以实际输出采样率分频，80 Hz 处衰减约 3 dB。 */
    synchronized void apply(float[] samples, int rate) {
        if (sampleRate != rate) {
            double k = Math.tan(Math.PI * Math.min(80.0 / rate, 0.45));
            double norm = 1.0 / (1.0 + Math.sqrt(2.0) * k + k * k);
            b0 = k * k * norm;
            a1 = 2.0 * (k * k - 1.0) * norm;
            a2 = (1.0 - Math.sqrt(2.0) * k + k * k) * norm;
            sampleRate = rate;
            reset();
        }
        for (int i = 0; i < samples.length; i++) {
            double input = b0 * samples[i];
            double output = input + delay1;
            delay1 = 2.0 * input - a1 * output + delay2;
            delay2 = input - a2 * output;
            samples[i] = (float) output;
        }
    }

    /** 跳播、切换声位或声源中断时丢弃上段节目留下的低频尾音。 */
    synchronized void reset() {
        delay1 = 0;
        delay2 = 0;
    }
}
