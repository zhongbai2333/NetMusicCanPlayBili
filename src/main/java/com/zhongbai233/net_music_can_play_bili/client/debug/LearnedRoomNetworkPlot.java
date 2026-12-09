package com.zhongbai233.net_music_can_play_bili.client.debug;

import com.zhongbai233.net_music_can_play_bili.media.audio.LearnedRoomEnvelope.Trace;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** 对实际小模型建立三层立体布局，绘制有明确贡献的边和全部节点。 */
final class LearnedRoomNetworkPlot {
    private static final int INPUTS = 72;
    private static final int HIDDEN = 48;
    private static final int OUTPUTS = 40;
    private static final int NODES = INPUTS + HIDDEN + OUTPUTS;
    private static final int POSITIVE = 0x67EBD7;
    private static final int NEGATIVE = 0xFF9B72;
    private static final int[] LAYER_COLORS = {0x7CAFFF, 0x65F5DF, 0xD1ABFF};
    private static final float LAYER_SPACING = 2.2f;

    record Link(int from, int to, float value) {}

    /** 一次推理共享同一组静态亮度和边，镜头动画可以逐帧重投影。 */
    static final class Graph {
        private final float[] intensity;
        private final List<Link> links;
        private final float incomingMax, outgoingMax;

        private Graph(float[] intensity, List<Link> links, float incomingMax, float outgoingMax) {
            this.intensity = intensity;
            this.links = List.copyOf(links);
            this.incomingMax = incomingMax;
            this.outgoingMax = outgoingMax;
        }

        int nodeCount() { return intensity.length; }
        List<Link> links() { return links; }
    }

    @FunctionalInterface
    interface Quads {
        void draw(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3, int color);
    }

    private LearnedRoomNetworkPlot() {}

    /** 每个有效隐藏节点与输出各保留绝对贡献最大的两条入边。 */
    static Graph graph(@Nullable Trace trace) {
        var intensity = new float[NODES];
        var links = new ArrayList<Link>();
        if (trace == null) return new Graph(intensity, links, 0, 0);
        float inputPeak = 0, hiddenPeak = 0, outputPeak = 0;
        for (int i = 0; i < INPUTS; i++) inputPeak = Math.max(inputPeak, Math.abs(trace.input(i)));
        for (int i = 0; i < HIDDEN; i++) hiddenPeak = Math.max(hiddenPeak, trace.activation(i));
        for (int i = 0; i < OUTPUTS; i++) outputPeak = Math.max(outputPeak, Math.abs(trace.output(i)));
        for (int i = 0; i < INPUTS; i++) intensity[i] = brightness(trace.input(i), inputPeak);
        for (int i = 0; i < HIDDEN; i++) intensity[INPUTS + i] = brightness(trace.activation(i), hiddenPeak);
        for (int i = 0; i < OUTPUTS; i++) intensity[INPUTS + HIDDEN + i] = brightness(trace.output(i), outputPeak);

        float incomingMax = 0, outgoingMax = 0;
        for (int hidden = 0; hidden < HIDDEN; hidden++) {
            if (trace.activation(hidden) == 0) continue;
            int first = -1, second = -1;
            float a = 0, b = 0;
            for (int input = 0; input < INPUTS; input++) {
                float value = trace.inputContribution(input, hidden);
                if (Math.abs(value) > Math.abs(a)) {
                    second = first;
                    b = a;
                    first = input;
                    a = value;
                } else if (Math.abs(value) > Math.abs(b)) {
                    second = input;
                    b = value;
                }
            }
            if (first >= 0) links.add(new Link(first, INPUTS + hidden, a));
            if (second >= 0) links.add(new Link(second, INPUTS + hidden, b));
            incomingMax = Math.max(incomingMax, Math.abs(a));
        }
        for (int output = 0; output < OUTPUTS; output++) {
            int first = -1, second = -1;
            float a = 0, b = 0;
            for (int hidden = 0; hidden < HIDDEN; hidden++) {
                float value = trace.contribution(hidden, output);
                if (Math.abs(value) > Math.abs(a)) {
                    second = first;
                    b = a;
                    first = hidden;
                    a = value;
                } else if (Math.abs(value) > Math.abs(b)) {
                    second = hidden;
                    b = value;
                }
            }
            if (first >= 0) links.add(new Link(INPUTS + first, INPUTS + HIDDEN + output, a));
            if (second >= 0) links.add(new Link(INPUTS + second, INPUTS + HIDDEN + output, b));
            outgoingMax = Math.max(outgoingMax, Math.abs(a));
        }
        return new Graph(intensity, links, incomingMax, outgoingMax);
    }

    private static float brightness(float value, float max) {
        return max > 0 ? (float) Math.sqrt(Math.abs(value) / max) : 0;
    }

    /** CPU 端做透视投影，把有深度的节点和连线输出为批量 GUI 四边形。 */
    static void draw(Graph graph, float left, float top, float width, float height, double orbit, double replay, Quads sink) {
        var camera = new Camera(left, top, width, height, orbit);
        var x = new float[NODES];
        var y = new float[NODES];
        var depth = new float[NODES];
        var order = new int[NODES];
        int start = 0;
        for (int layer = 0; layer < 3; layer++) {
            int columns = columns(layer);
            int rows = rows(layer);
            float worldX = (layer - 1) * LAYER_SPACING;
            for (int row = 0; row < rows; row++) {
                for (int column = 0; column < columns; column++) {
                    camera.project(worldX, ((rows - 1) * .5f - row) * .27f, (column - (columns - 1) * .5f) * .29f);
                    int index = start + row * columns + column;
                    x[index] = camera.x;
                    y[index] = camera.y;
                    depth[index] = camera.depth;
                    order[index] = index;
                }
            }
            frame(camera, sink, worldX, rows * .135f + .08f, columns * .145f + .08f, LAYER_COLORS[layer]);
            start += rows * columns;
        }
        floor(camera, sink);
        for (var link : graph.links) {
            boolean inbound = link.to() < INPUTS + HIDDEN;
            float amount = brightness(link.value(), inbound ? graph.incomingMax : graph.outgoingMax);
            int color = link.value() > 0 ? POSITIVE : NEGATIVE;
            int a = link.from(), b = link.to();
            line(sink, x[a], y[a], x[b], y[b], .42f + amount * .45f, rgba(color, 20 + (int) (amount * 85)));
            // 每次以最新一帧数据回放，动画时间仅供观看。
            double travel = (replay - (inbound ? .10 : .68) - (a % 7) * .023) / .76;
            if (travel >= 0 && travel <= 1) {
                float t = (float) travel;
                float begin = Math.max(0, t - .14f);
                float px = lerp(x[a], x[b], t), py = lerp(y[a], y[b], t);
                line(sink, lerp(x[a], x[b], begin), lerp(y[a], y[b], begin), px, py, .8f + amount,
                        rgba(color, 90 + (int) (amount * 150)));
                diamond(sink, px, py, .7f + amount * 1.15f, rgba(color, 235));
            }
        }
        for (int i = 1; i < order.length; i++) {
            int entry = order[i], j = i - 1;
            while (j >= 0 && depth[order[j]] < depth[entry]) {
                order[j + 1] = order[j];
                j--;
            }
            order[j + 1] = entry;
        }
        for (int i : order) {
            int layer = i < INPUTS ? 0 : i < INPUTS + HIDDEN ? 1 : 2;
            int color = LAYER_COLORS[layer];
            float value = graph.intensity[i];
            float radius = Math.clamp(camera.unit * (.027f + value * .019f) * Camera.DISTANCE / depth[i], 1, 4.2f);
            if (value > .12f) {
                diamond(sink, x[i], y[i], radius * 3, rgba(color, (int) (value * 24)));
                diamond(sink, x[i], y[i], radius * 1.85f, rgba(color, (int) (value * 52)));
            }
            diamond(sink, x[i], y[i], radius, rgba(color, 62 + (int) (value * 193)));
            if (value > .5f) diamond(sink, x[i], y[i], radius * .43f, rgba(0xF4FAFF, (int) (value * 220)));
        }
    }

    private static int rows(int layer) { return layer == 0 ? 9 : 8; }

    private static int columns(int layer) { return layer == 0 ? 8 : layer == 1 ? 6 : 5; }

    private static void frame(Camera camera, Quads sink, float x, float y, float z, int color) {
        segment(camera, sink, x, -y, -z, x, y, -z, rgba(color, 82));
        segment(camera, sink, x, y, -z, x, y, z, rgba(color, 82));
        segment(camera, sink, x, y, z, x, -y, z, rgba(color, 82));
        segment(camera, sink, x, -y, z, x, -y, -z, rgba(color, 82));
        for (int row = -2; row <= 2; row++) {
            float at = row * y / 3;
            segment(camera, sink, x, at, -z, x, at, z, rgba(color, 32));
        }
    }

    private static void floor(Camera camera, Quads sink) {
        for (int i = -6; i <= 6; i++) {
            float x = i * .49f;
            segment(camera, sink, x, -1.47f, -1.25f, x, -1.47f, 1.25f, 0x384B648A);
        }
        for (int i = -3; i <= 3; i++) {
            float z = i * .4f;
            segment(camera, sink, -2.94f, -1.47f, z, 2.94f, -1.47f, z, 0x384B648A);
        }
    }

    private static void segment(Camera camera, Quads sink, float ax, float ay, float az,
            float bx, float by, float bz, int color) {
        camera.project(ax, ay, az);
        float fromX = camera.x, fromY = camera.y;
        camera.project(bx, by, bz);
        line(sink, fromX, fromY, camera.x, camera.y, .55f, color);
    }

    private static void line(Quads sink, float ax, float ay, float bx, float by, float width, int color) {
        float dx = bx - ax, dy = by - ay;
        float length = (float) Math.sqrt(dx * dx + dy * dy);
        if (length < .01f) return;
        float nx = -.5f * width * dy / length, ny = .5f * width * dx / length;
        sink.draw(ax - nx, ay - ny, ax + nx, ay + ny, bx + nx, by + ny, bx - nx, by - ny, color);
    }

    private static void diamond(Quads sink, float x, float y, float radius, int color) {
        sink.draw(x, y - radius, x - radius, y, x, y + radius, x + radius, y, color);
    }

    private static int rgba(int rgb, int alpha) { return alpha << 24 | rgb; }

    private static float lerp(float from, float to, float t) { return from + (to - from) * t; }

    /** 小范围环绕保持输入到输出的阅读方向，同时让三个平面的深度可见。 */
    private static final class Camera {
        static final float DISTANCE = 7.1f;
        final float sinYaw, cosYaw, sinPitch, cosPitch;
        float centerX, centerY, unit = 1;
        float x, y, depth;
        private float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY;
        private float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;

        Camera(float left, float top, float width, float height, double time) {
            double yaw = .37 + .24 * Math.sin(time * .70);
            double pitch = .34 + .07 * Math.sin(time * .49);
            sinYaw = (float) Math.sin(yaw);
            cosYaw = (float) Math.cos(yaw);
            sinPitch = (float) Math.sin(pitch);
            cosPitch = (float) Math.cos(pitch);
            // 用平面的四角和地面边界适配当前视角，预留节点光晕所需空间。
            for (int a = -1; a <= 1; a += 2) {
                for (int b = -1; b <= 1; b += 2) {
                    for (int layer = 0; layer < 3; layer++) {
                        include((layer - 1) * LAYER_SPACING, a * (rows(layer) * .135f + .08f),
                                b * (columns(layer) * .145f + .08f));
                    }
                    include(a * 2.94f, -1.47f, b * 1.25f);
                }
            }
            float pad = Math.clamp(height * .035f, 6, 14);
            unit = Math.min((width - 2 * pad) / (maxX - minX), (height - 2 * pad) / (maxY - minY));
            centerX = left + width / 2 - (minX + maxX) * unit / 2;
            centerY = top + height / 2 - (minY + maxY) * unit / 2;
        }

        private void include(float px, float py, float pz) {
            project(px, py, pz);
            minX = Math.min(minX, x);
            minY = Math.min(minY, y);
            maxX = Math.max(maxX, x);
            maxY = Math.max(maxY, y);
        }

        void project(float px, float py, float pz) {
            float horizontal = px * cosYaw + pz * sinYaw;
            float rotatedDepth = pz * cosYaw - px * sinYaw;
            float vertical = py * cosPitch - rotatedDepth * sinPitch;
            depth = DISTANCE + rotatedDepth * cosPitch + py * sinPitch;
            float scale = DISTANCE * unit / depth;
            x = centerX + horizontal * scale;
            y = centerY - vertical * scale;
        }
    }
}
