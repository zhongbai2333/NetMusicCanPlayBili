package com.zhongbai233.net_music_can_play_bili.bili;

/** 配对的四阶 Linkwitz–Riley 分频。两支同相，80 Hz 处各有一半振幅。 */
final class SpeakerCrossover {
    private final int rate;
    private final Section low1, low2, high1, high2;
    private float blend;

    SpeakerCrossover(int rate) {
        this.rate = rate;
        double k = Math.tan(Math.PI * Math.min(.45, 80.0 / rate));
        double norm = 1 / (1 + Math.sqrt(2) * k + k * k);
        double a1 = 2 * (k * k - 1) * norm, a2 = (1 - Math.sqrt(2) * k + k * k) * norm;
        double low = k * k * norm;
        low1 = new Section(low, 2 * low, a1, a2);
        low2 = new Section(low, 2 * low, a1, a2);
        high1 = new Section(norm, -2 * norm, a1, a2);
        high2 = new Section(norm, -2 * norm, a1, a2);
    }

    /** 原地留下主箱信号，各主箱的低频在限幅前汇入同一份低音炮节目。 */
    void split(float[] main, float[] bass, boolean enabled, float bassShare) {
        float step = 1f / Math.max(1, rate / 100);
        for (int i = 0; i < main.length; i++) {
            blend = enabled ? Math.min(1, blend + step) : Math.max(0, blend - step);
            double input = main[i], low = low2.next(low1.next(input)), high = high2.next(high1.next(input));
            main[i] = (float) (input + blend * (high - input));
            if (bass != null) bass[i] += (float) (blend * low * bassShare);
        }
    }

    boolean active() { return blend > 0; }

    private static final class Section {
        private final double b0, b1, a1, a2;
        private double z1, z2;

        Section(double b0, double b1, double a1, double a2) {
            this.b0 = b0;
            this.b1 = b1;
            this.a1 = a1;
            this.a2 = a2;
        }

        double next(double input) {
            double output = b0 * input + z1;
            z1 = b1 * input - a1 * output + z2;
            z2 = b0 * input - a2 * output;
            return output;
        }
    }
}
