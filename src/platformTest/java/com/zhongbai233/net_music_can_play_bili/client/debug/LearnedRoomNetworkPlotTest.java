package com.zhongbai233.net_music_can_play_bili.client.debug;

import com.zhongbai233.net_music_can_play_bili.media.audio.LearnedRoomEnvelope;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

class LearnedRoomNetworkPlotTest {
    @Test
    void showsAllNodesAndOnlyRealContributions() throws Exception {
        var trace = new LearnedRoomEnvelope().inspect(fixture()).trace();
        var graph = LearnedRoomNetworkPlot.graph(trace);
        assertEquals(160, graph.nodeCount());
        assertFalse(graph.links().isEmpty());
        assertTrue(graph.links().size() <= 176);
        var incoming = new int[graph.nodeCount()];
        for (var link : graph.links()) {
            incoming[link.to()]++;
            assertTrue(incoming[link.to()] <= 2);
            assertNotEquals(0, link.value());
            if (link.to() < 120) {
                assertTrue(link.from() < 72);
                assertTrue(trace.activation(link.to() - 72) > 0);
                assertEquals(trace.inputContribution(link.from(), link.to() - 72), link.value());
            } else {
                assertTrue(link.from() >= 72 && link.from() < 120);
                assertEquals(trace.contribution(link.from() - 72, link.to() - 120), link.value());
            }
        }
    }

    @Test
    void projectionStaysInsideTheViewAtDifferentAspectRatios() throws Exception {
        var graph = LearnedRoomNetworkPlot.graph(new LearnedRoomEnvelope().inspect(fixture()).trace());
        for (int[] size : new int[][]{{194, 71}, {550, 300}, {810, 122}}) {
            for (int turn = 0; turn < 32; turn++) {
                int[] quads = {0};
                LearnedRoomNetworkPlot.draw(graph, 0, 0, size[0], size[1], turn / 4.0, .70,
                        (x0, y0, x1, y1, x2, y2, x3, y3, color) -> {
                            assertTrue(Math.min(Math.min(x0, x1), Math.min(x2, x3)) >= 0);
                            assertTrue(Math.min(Math.min(y0, y1), Math.min(y2, y3)) >= 0);
                            assertTrue(Math.max(Math.max(x0, x1), Math.max(x2, x3)) <= size[0]);
                            assertTrue(Math.max(Math.max(y0, y1), Math.max(y2, y3)) <= size[1]);
                            quads[0]++;
                        });
                assertTrue(quads[0] >= graph.nodeCount() && quads[0] < 1250);
            }
        }
    }

    @Test
    void exportReplayFramesOnRequest() throws Exception {
        String output = System.getenv("NCPB_MLP_NETWORK_PREVIEW");
        if (output == null) return;
        Path folder = Path.of(output);
        Files.createDirectories(folder);
        var graph = LearnedRoomNetworkPlot.graph(new LearnedRoomEnvelope().inspect(fixture()).trace());
        preview(graph, .66, folder.resolve("preview.png"));
        for (int frame = 0; frame < 126; frame++) {
            preview(graph, frame / 30.0, folder.resolve(String.format(Locale.ROOT, "frame-%04d.png", frame)));
        }
    }

    private static float[] fixture() throws Exception {
        String folder = System.getenv("NCPB_REVERB_LEARNING_OUTPUT");
        var result = new float[72];
        if (folder == null) return result;
        var bytes = ByteBuffer.wrap(Files.readAllBytes(Path.of(folder, "crosscheck.f32"))).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < result.length; i++) result[i] = bytes.getFloat();
        return result;
    }

    /** 离线回放沿用 HUD 的透视和顶点，标题注明数据来源和回放状态。 */
    private static void preview(LearnedRoomNetworkPlot.Graph graph, double seconds, Path file) throws Exception {
        var image = new BufferedImage(960, 540, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setPaint(new GradientPaint(0, 0, Color.decode("#091220"), 960, 540, Color.decode("#23334a")));
            g.fillRect(0, 0, 960, 540);
            g.setColor(Color.decode("#617990"));
            g.drawRect(20, 20, 919, 499);
            g.drawLine(38, 104, 922, 104);
            g.drawLine(38, 468, 922, 468);
            g.setColor(Color.decode("#65f5df"));
            g.fillRect(38, 20, 144, 3);
            g.setColor(Color.decode("#f0f5fc"));
            g.setFont(new Font("SansSerif", Font.BOLD, 25));
            g.drawString("ACOUSTIC MLP", 38, 59);
            g.setColor(Color.decode("#96B0C9"));
            g.setFont(new Font("Monospaced", Font.PLAIN, 15));
            g.drawString("72 INPUTS   /   48 ReLU   /   40 OUTPUTS", 39, 85);
            g.drawString("TRACE REPLAY", 811, 58);
            g.drawString(graph.links().size() + " weighted links", 758, 85);
            g.setColor(Color.decode("#7CAFFF"));
            g.drawString("INPUT", 39, 500);
            g.setColor(Color.decode("#65F5DF"));
            g.drawString("ReLU", 121, 500);
            g.setColor(Color.decode("#D1ABFF"));
            g.drawString("OUTPUT", 194, 500);
            g.setColor(Color.decode("#96B0C9"));
            g.drawString("NCPB / recorded inference", 681, 500);
            var quad = new Path2D.Float();
            LearnedRoomNetworkPlot.draw(graph, 28, 110, 904, 350, seconds, seconds,
                    (x0, y0, x1, y1, x2, y2, x3, y3, color) -> {
                        quad.reset();
                        quad.moveTo(x0, y0);
                        quad.lineTo(x1, y1);
                        quad.lineTo(x2, y2);
                        quad.lineTo(x3, y3);
                        quad.closePath();
                        g.setColor(new Color(color, true));
                        g.fill(quad);
                    });
        } finally {
            g.dispose();
        }
        assertTrue(ImageIO.write(image, "png", file.toFile()));
    }
}
