package com.zhongbai233.net_music_can_play_bili.client.debug;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.zhongbai233.net_music_can_play_bili.client.audio.LearnedRoomHudSnapshot.Sample;
import com.zhongbai233.net_music_can_play_bili.media.audio.LearnedRoomEnvelope.Trace;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.network.chat.Component;
import org.joml.Matrix3x2f;
import org.jspecify.annotations.Nullable;

/** 大画幅的网络展示使用同一份推理快照，只提交一个批量绘制状态。 */
final class LearnedRoomNetworkHud {
    private static final int TEXT = 0xFFF0F5FC;
    private static final int MUTED = 0xFF94ACC5;
    private static final int CYAN = 0xFF65F5DF;
    private static final int AMBER = 0xFFFF9B72;
    private @Nullable Trace previous;
    private LearnedRoomNetworkPlot.Graph graph = LearnedRoomNetworkPlot.graph(null);
    private long openedAt;

    void reset() {
        openedAt = System.nanoTime();
        previous = null;
        graph = LearnedRoomNetworkPlot.graph(null);
    }

    void draw(GuiGraphicsExtractor g, Font font, @Nullable Sample sample, boolean enabled) {
        long now = System.nanoTime();
        Trace trace = sample == null || !enabled ? null : sample.trace();
        if (trace != previous) {
            previous = trace;
            graph = LearnedRoomNetworkPlot.graph(trace);
        }
        int w = Math.min(g.guiWidth() - 20, Math.min(840, (int) (g.guiWidth() * .88)));
        int h = Math.min(g.guiHeight() - 40, Math.min(490, (int) (g.guiHeight() * .77)));
        if (w < 196 || h < 130) return;
        int x = (g.guiWidth() - w) / 2, y = (g.guiHeight() - h) / 2 - 5;
        int right = x + w, bottom = y + h;
        g.fillGradient(x, y, right, bottom, 0xF20B1423, 0xF21B2539);
        g.fill(x, y, right, y + 1, 0xFF416070);
        g.fill(x + 10, y, x + 104, y + 2, CYAN);
        g.fill(x + 10, y + 30, right - 10, y + 31, 0x665C7791);
        g.fill(x + 10, bottom - 24, right - 10, bottom - 23, 0x665C7791);
        g.text(font, "ACOUSTIC MLP", x + 12, y + 8, TEXT, false);
        g.text(font, "72 / 48 / 40", x + 12, y + 19, MUTED, false);
        if (enabled && sample != null) {
            rightText(g, font, "TRACE REPLAY", right - 12, y + 8, CYAN);
            if (w >= 260) rightText(g, font, sample.source().toShortString() + "  |  " + graph.links().size() + " links",
                    right - 12, y + 19, MUTED);
        } else if (enabled) {
            rightText(g, font, "Awaiting inference", right - 12, y + 8, MUTED);
        } else {
            var off = Component.translatable("options.off");
            g.text(font, off, right - 12 - font.width(off), y + 8, MUTED, false);
        }

        int sceneX = x + 10, sceneY = y + 33, sceneW = w - 20, sceneH = h - 60;
        var pose = new Matrix3x2f(g.pose());
        var sceneBounds = new ScreenRectangle(sceneX, sceneY, sceneW, sceneH).transformMaxBounds(pose);
        var parentClip = g.peekScissorStack();
        var clip = parentClip == null ? sceneBounds : parentClip.intersection(sceneBounds);
        if (clip != null) {
            double orbit = (now - openedAt) / 1_000_000_000.0;
            double replay = orbit % 4.2;
            g.submitGuiElementRenderState(new NetworkState(pose, clip, graph, sceneX, sceneY, sceneW, sceneH, orbit, replay));
        }

        int footerY = bottom - 15;
        g.text(font, "Input", x + 12, footerY, 0xFF7CAFFF, false);
        g.text(font, "ReLU", x + 48, footerY, CYAN, false);
        g.text(font, "Output", x + 78, footerY, 0xFFD1ABFF, false);
        if (w >= 220) {
            rightText(g, font, "−", right - 12, footerY, AMBER);
            rightText(g, font, "+", right - 28, footerY, CYAN);
        }
    }

    private static void rightText(GuiGraphicsExtractor g, Font font, String text, int edge, int y, int color) {
        g.text(font, text, edge - font.width(text), y, color, false);
    }

    /** 顶点生成只使用冻结数据，不读取世界或访问音频设备。 */
    private record NetworkState(Matrix3x2f pose, ScreenRectangle clip, LearnedRoomNetworkPlot.Graph graph,
            int left, int top, int width, int height, double orbit, double replay) implements GuiElementRenderState {
        @Override
        public void buildVertices(VertexConsumer vertices) {
            LearnedRoomNetworkPlot.draw(graph, left, top, width, height, orbit, replay,
                    (x0, y0, x1, y1, x2, y2, x3, y3, color) -> {
                        vertices.addVertexWith2DPose(pose, x0, y0).setColor(color);
                        vertices.addVertexWith2DPose(pose, x1, y1).setColor(color);
                        vertices.addVertexWith2DPose(pose, x2, y2).setColor(color);
                        vertices.addVertexWith2DPose(pose, x3, y3).setColor(color);
                    });
        }

        @Override public RenderPipeline pipeline() { return RenderPipelines.GUI; }
        @Override public TextureSetup textureSetup() { return TextureSetup.noTexture(); }
        @Override public ScreenRectangle bounds() { return clip; }
        @Override public ScreenRectangle scissorArea() { return clip; }
    }
}
