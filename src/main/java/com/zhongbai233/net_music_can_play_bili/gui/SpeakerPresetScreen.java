package com.zhongbai233.net_music_can_play_bili.gui;

import com.zhongbai233.net_music_can_play_bili.link.SpeakerPreset;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerDeploymentRequest;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerDeploymentStatus;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** 音源配置中的预设总览。确认后等待服务器接受，再把同一份布景和清单交给游戏 HUD。 */
final class SpeakerPresetScreen extends Screen {
    /** 返回时恢复原音源面板。 */
    private final Screen parent;
    /** 当前面板的音源方块。 */
    private final BlockPos source;
    /** 打开面板时的维度，用于区分跨维度的同坐标设备。 */
    private final Identifier dimension;
    /** 正在预览的清单。 */
    private SpeakerPreset preset;
    /** 请求等待期间防止重复提交。 */
    private int pendingRequest;
    /** 拒绝时在当前页提示，玩家可以返回或重试。 */
    private boolean rejected;

    SpeakerPresetScreen(Screen parent, BlockPos source) {
        super(SpeakerDeploymentHud.text("entry"));
        this.parent = parent;
        this.source = source.immutable();
        dimension = minecraft.level.dimension().identifier();
        var current = SpeakerDeploymentHud.current(source);
        preset = current == null ? SpeakerPreset.CINEMA : current;
    }

    @Override
    protected void init() {
        int half = Math.min(width / 2 - 6, 132), cy = height - 25;
        button(width / 2 - half, 7, 26, Component.literal("‹"), () -> cycle(-1));
        button(width / 2 + half - 26, 7, 26, Component.literal("›"), () -> cycle(1));
        boolean guide = SpeakerDeploymentHud.current(source) != null;
        int columns = 2 + (guide ? 1 : 0) + (preset.supportsSeatCalibration() ? 1 : 0);
        int interval = Math.min(96, (width - 10) / columns);
        int x = (width - interval * columns) / 2;
        button(x, cy, interval - 2, Component.translatable("gui.back"), this::onClose);
        button(x += interval, cy, interval - 2, SpeakerDeploymentHud.text(pendingRequest != 0 ? "waiting" : "start"),
                () -> request(preset.id));
        if (preset.supportsSeatCalibration())
            button(x += interval, cy, interval - 2, SpeakerCalibrationScreen.text("title"),
                    () -> SpeakerCalibrationScreen.begin(dimension, source, preset))
                    .setTooltip(net.minecraft.client.gui.components.Tooltip.create(SpeakerCalibrationScreen.text("entry_hint")));
        if (guide)
            button(x + interval, cy, interval - 2, SpeakerDeploymentHud.text("stop"), () -> request(""));
    }

    private BlackGoldButton button(int x, int y, int w, Component label, Runnable action) {
        var button =
                addRenderableWidget(new BlackGoldButton(x, y, w, 18, label, b -> action.run(), BlackGoldScreen.GOLD));
        button.active = pendingRequest == 0;
        return button;
    }

    private void cycle(int step) {
        var presets = SpeakerPreset.values();
        preset = presets[Math.floorMod(preset.ordinal() + step, presets.length)];
        rejected = false;
        rebuildWidgets();
    }

    /** 将选择送到原音源，成功回包前继续显示总览。 */
    private void request(String id) {
        var connection = minecraft.getConnection();
        if (connection == null) {
            rejected();
            return;
        }
        pendingRequest = ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
        rejected = false;
        rebuildWidgets();
        connection.send(new SpeakerDeploymentRequest(dimension, source, id, pendingRequest));
    }

    boolean matches(SpeakerDeploymentStatus packet) {
        return source.equals(packet.source()) && dimension.equals(packet.dimension()) && minecraft.level != null
                && dimension.equals(minecraft.level.dimension().identifier());
    }
    boolean answers(SpeakerDeploymentStatus packet) {
        return pendingRequest != 0 && pendingRequest == packet.requestId();
    }
    void rejected() {
        pendingRequest = 0;
        rejected = true;
        rebuildWidgets();
    }
    void stopped(SpeakerDeploymentStatus packet) {
        if (answers(packet))
            minecraft.setScreen(parent);
        else
            rebuildWidgets();
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
    @Override
    public boolean isPauseScreen() {
        return false;
    }
    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        g.fill(0, 0, width, height, 0xF21C2B2C);
        g.centeredText(font, SpeakerDeploymentHud.text("preset." + preset.id), width / 2, 12, 0xFFFFD78C);
        SpeakerDeploymentHud.draw(g, preset, 0, 0, 0, 0, true);
        if (rejected)
            g.centeredText(font, SpeakerDeploymentHud.text("rejected"), width / 2, height - 38, 0xFFFFB49E);
        super.extractRenderState(g, mx, my, partial);
    }
}
