package com.zhongbai233.net_music_can_play_bili.client.debug;

import com.zhongbai233.net_music_can_play_bili.bili.BiliConfig;
import com.zhongbai233.net_music_can_play_bili.client.audio.ClientAudioOutputRegistry;
import com.zhongbai233.net_music_can_play_bili.client.audio.LearnedRoomHudSnapshot;
import com.zhongbai233.net_music_can_play_bili.media.audio.LearnedRoomEnvelope;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

import java.util.Locale;

/** 绘制混响诊断快照，或者查看该次推理的隐藏层激活。 */
@EventBusSubscriber(Dist.CLIENT)
public final class LearnedRoomHudRenderer {
    private static final int WIDTH = 270;
    private static final int PAD = 8;
    private static final int TEXT = 0xFFF0F5FC;
    private static final int MUTED = 0xFFBAC8D9;
    private static final int ACCENT = 0xFF79DCDB;
    private static final int[] BAND_COLORS = {0xFF71DCCA, 0xFF88B5FF, 0xFFFFBD7A};
    private static final String[] BANDS = {"LOW", "MID", "HIGH"};
    private enum View { ACOUSTICS, NEURONS, NETWORK }
    private static final LearnedRoomNetworkHud NETWORK = new LearnedRoomNetworkHud();
    private static View view = View.ACOUSTICS;
    private static int output = -1;

    private LearnedRoomHudRenderer() {}

    /** 默认显示声学数据。 */
    public static void acoustics() {
        view = View.ACOUSTICS;
        ClientAudioOutputRegistry.setLearnedRoomHudEnabled(true);
    }

    /** 负数为查看 ReLU 激活，其余索引查看对单个输出的直接贡献。 */
    public static void neurons(int outputIndex) {
        view = View.NEURONS;
        output = outputIndex;
        ClientAudioOutputRegistry.setLearnedRoomHudEnabled(true);
    }

    /** 切换到适合录屏的立体网络展示。 */
    public static void network() {
        view = View.NETWORK;
        NETWORK.reset();
        ClientAudioOutputRegistry.setLearnedRoomHudEnabled(true);
    }

    @SubscribeEvent
    public static void render(RenderGuiEvent.Post event) {
        if (!ClientAudioOutputRegistry.learnedRoomHudEnabled()) return;
        var client = Minecraft.getInstance();
        if (client.level == null || client.screen != null || client.getOverlay() != null || client.options.hideGui) return;
        var graphics = event.getGuiGraphics();
        var data = ClientAudioOutputRegistry.learnedRoomHud();
        var sample = data.sample();
        boolean enabled = BiliConfig.speakerLearnedReverbEnabled && BiliConfig.speakerReverbEnabled
                && BiliConfig.speakerOcclusionEnabled;
        if (view == View.NETWORK) {
            NETWORK.draw(graphics, client.font, sample, enabled);
            return;
        }
        boolean neurons = view == View.NEURONS;
        int height = neurons ? (sample == null ? 54 : 134)
                : (sample == null ? 58 : 152) + data.groups().size() * 12;
        var layout = DebugHudLayout.plan(graphics.guiWidth(), graphics.guiHeight(), false, WIDTH, height, PAD);
        if (!layout.visible()) return;
        var pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(PAD, graphics.guiHeight() - PAD - layout.renderedHeight());
        pose.scale(layout.scale(), layout.scale());
        try {
            graphics.fill(0, 0, WIDTH, height, 0xEE121A24);
            graphics.fill(0, 0, WIDTH, 2, ACCENT);
            var font = client.font;
            label(graphics, font, neurons ? "MLP / ReLU" : "MLP / Reverb", PAD, 8, TEXT);
            if (!enabled) {
                label(graphics, font, "MLP", PAD, 24, MUTED);
                graphics.text(font, Component.translatable("options.off"), 36, 24, MUTED, false);
                return;
            }
            if (neurons) drawNeurons(graphics, font, sample);
            else drawAcoustics(graphics, font, data, sample);
        } finally {
            pose.popMatrix();
        }
    }

    private static void drawAcoustics(GuiGraphicsExtractor g, Font font, LearnedRoomHudSnapshot data,
            LearnedRoomHudSnapshot.Sample sample) {
        label(g, font, format("%d/%d sources    %d slots    %d draining", data.speakers(), data.eligible(),
                data.slots(), data.retiring()), PAD, 22, MUTED);
        String phase = switch (data.phase()) {
            case IDLE -> "Idle";
            case SAMPLING -> format("Probe %d/%d rays", data.rays(), data.maxRays());
            case RENDERING -> "MLP / IR running";
            case WAITING_SLOT -> "Waiting for slot";
            case FAILED -> "MLP unavailable";
        };
        if (data.source() != null) phase += "    " + data.source().toShortString();
        label(g, font, phase, PAD, 34, ACCENT);
        int rows = 52;
        if (sample != null) {
            label(g, font, "Prediction  " + sample.source().toShortString() + "    "
                    + (sample.outcome() == LearnedRoomHudSnapshot.Outcome.RETAINED ? "old IR retained" : "IR queued"),
                    PAD, 48, TEXT);
            chart(g, font, sample.trace());
            String probe = sample.geometryNanos() < 0 ? "Probe —" : format("Probe %.2f ms · max %.2f ms",
                    sample.geometryNanos() / 1e6, sample.maxSliceNanos() / 1e6);
            label(g, font, probe, PAD, 121, MUTED);
            label(g, font, format("%s %.1f µs · IR %.2f ms · %d ms tail", sample.trace().hallModel() ? "Hall" : "MLP",
                    sample.trace().inferenceNanos() / 1e3, sample.trace().synthesisNanos() / 1e6,
                    millis(sample.impulseFrames())), PAD, 133, MUTED);
            rows = 146;
        }
        for (var group : data.groups()) {
            String tail = group.impulseFrames() == 0 ? "pending" : millis(group.impulseFrames()) + " ms";
            if (group.stale() && group.impulseFrames() > 0) tail += " ~";
            label(g, font, format("%-7s %s  %d/%d  %s", group.route().name().toLowerCase(Locale.ROOT),
                    group.anchor().toShortString(), group.bound(), group.members(), tail), PAD, rows, MUTED);
            rows += 12;
        }
    }

    /** 三色柱显示模型输出，白色标记显示同一频段的低预算观测。 */
    private static void chart(GuiGraphicsExtractor g, Font font, LearnedRoomEnvelope.Trace trace) {
        int left = 33, bottom = 102, chartHeight = 33;
        g.fill(left, bottom - chartHeight, WIDTH - PAD, bottom, 0xFF202B3A);
        label(g, font, "-20", PAD, 68, MUTED);
        label(g, font, "-90", PAD, 94, MUTED);
        for (int bin = 0; bin < 10; bin++) {
            int x = left + 2 + bin * 23;
            for (int band = 0; band < 3; band++) {
                int control = bin * 3 + band;
                double energy = power(trace.output(control));
                int bx = x + band * 6;
                int y = bottom - barHeight(energy, chartHeight);
                if (y < bottom) g.fill(bx, y, bx + 5, bottom, BAND_COLORS[band]);
                int observed = barHeight(power(trace.observation(28 + control)), chartHeight);
                if (observed > 0) g.fill(bx, bottom - observed, bx + 5, bottom - observed + 1, 0xEEFFFFFF);
            }
        }
        for (int band = 0; band < BANDS.length; band++) {
            label(g, font, BANDS[band], left + band * 31, 107, BAND_COLORS[band]);
        }
        label(g, font, "White: probe · dB", left + 102, 107, MUTED);
    }

    private static void drawNeurons(GuiGraphicsExtractor g, Font font, LearnedRoomHudSnapshot.Sample sample) {
        if (sample == null) {
            label(g, font, "Waiting for inference", PAD, 25, MUTED);
            return;
        }
        var trace = sample.trace();
        int selected = output;
        String detail;
        if (selected < 0) {
            int active = 0;
            for (int i = 0; i < trace.hiddenCount(); i++) if (trace.activation(i) > 0) active++;
            detail = format("%d → %d → %d    %d ReLU active", trace.inputCount(), trace.hiddenCount(),
                    trace.outputCount(), active);
        } else {
            int bin = selected < 30 ? selected / 3 : selected - 30;
            detail = format("#%d %s %d–%d ms · out %+.2f · bias %+.2f", selected + 1,
                    selected < 30 ? BANDS[selected % 3] : "PAN",
                    LearnedRoomHudSnapshot.timeEdgeMillis(bin), LearnedRoomHudSnapshot.timeEdgeMillis(bin + 1),
                    trace.output(selected), trace.bias(selected));
        }
        label(g, font, detail, PAD, 22, MUTED);
        label(g, font, "Input", PAD, 34, MUTED);
        for (int i = 0; i < trace.inputCount(); i++) {
            float value = trace.input(i);
            int alpha = 45 + Math.round(192 * Math.clamp(Math.abs(value) / 3, 0, 1));
            int x = 40 + i * 3;
            g.fill(x, 36, x + 2, 42, alpha << 24 | (value < 0 ? 0xEF957E : 0x46C9BD));
        }
        float peak = 0;
        for (int i = 0; i < trace.hiddenCount(); i++) {
            peak = Math.max(peak, Math.abs(neuron(trace, i, selected)));
        }
        for (int i = 0; i < trace.hiddenCount(); i++) {
            float value = neuron(trace, i, selected);
            int x = PAD + i % 8 * 32;
            int y = 49 + i / 8 * 12;
            g.fill(x, y, x + 29, y + 10, 0xFF253040);
            if (peak > 0 && value != 0) {
                int alpha = 45 + Math.round(192 * (float) Math.sqrt(Math.abs(value) / peak));
                g.fill(x, y, x + 29, y + 10, alpha << 24 | (value < 0 ? 0xEF957E : 0x46C9BD));
            }
            label(g, font, Integer.toString(i + 1), x + 3, y + 1, TEXT);
        }
        label(g, font, selected < 0 ? format("Peak %.3f", peak) : format("− / + contribution · peak %.3f", peak),
                PAD, 123, MUTED);
    }

    private static float neuron(LearnedRoomEnvelope.Trace trace, int i, int selected) {
        return selected < 0 ? trace.activation(i) : trace.contribution(i, selected);
    }

    private static double power(float control) { return Math.expm1(Math.clamp(control, 0, 16)) * 1e-9; }

    private static int barHeight(double power, int height) {
        double db = 10 * Math.log10(Math.max(1e-9, power));
        return Math.round((float) Math.clamp((db + 90) / 70, 0, 1) * height);
    }

    private static int millis(int frames) { return Math.round(frames / 48f); }

    private static String format(String pattern, Object... args) { return String.format(Locale.ROOT, pattern, args); }

    private static void label(GuiGraphicsExtractor g, Font font, String value, int x, int y, int color) {
        g.text(font, font.plainSubstrByWidth(value, WIDTH - PAD - x), x, y, color, false);
    }
}
