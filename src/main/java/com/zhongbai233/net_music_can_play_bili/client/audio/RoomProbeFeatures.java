package com.zhongbai233.net_music_can_play_bili.client.audio;

/** 将实际 Java 观测转换成和训练端相同的 72 个浮点输入。 */
final class RoomProbeFeatures {
    private static final int[] TIME_EDGES = {5, 10, 15, 20, 28, 40, 60, 90, 130, 180, 235};

    private RoomProbeFeatures() {}

    static int timeEdgeMillis(int edge) { return TIME_EDGES[edge] * 10; }

    static float[] encode(RoomLearningObservation observation) {
        return encode(observation.features(), observation.sparse());
    }

    static float[] encode(float[] geometry, double[][] sparse) {
        var input = new float[72];
        System.arraycopy(geometry, 0, input, 0, 28);
        encodeControls(sparse, input, 28);
        System.arraycopy(geometry, 28, input, 68, 4);
        return input;
    }

    static float[] controls(double[][] bands) {
        var controls = new float[40];
        encodeControls(bands, controls, 0);
        return controls;
    }

    private static void encodeControls(double[][] bands, float[] target, int offset) {
        for (int segment = 0; segment < TIME_EDGES.length - 1; segment++) {
            int first = TIME_EDGES[segment];
            int stop = TIME_EDGES[segment + 1];
            double left = 0;
            double right = 0;
            for (int band = 0; band < 3; band++) {
                double lowSide = 0;
                double highSide = 0;
                for (int bin = first; bin < stop; bin++) {
                    lowSide += bands[band][bin];
                    highSide += bands[band + 3][bin];
                }
                target[offset + 3 * segment + band] = (float) Math.log1p((lowSide + highSide) / ((stop - first) * 1e-9));
                left += lowSide;
                right += highSide;
            }
            target[offset + 30 + segment] = (float) ((right - left) / Math.max((stop - first) * 1e-9, right + left));
        }
    }
}
