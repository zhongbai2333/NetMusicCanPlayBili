package com.zhongbai233.net_music_can_play_bili.gui;

import com.zhongbai233.net_music_can_play_bili.blockentity.ProjectorPlacement;
import com.zhongbai233.net_music_can_play_bili.blockentity.ProjectionFrame;
import com.zhongbai233.net_music_can_play_bili.client.ProjectorFrameSelection;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

/** 投影设置主页保留播放选项，六项几何参数在同一页内切换为微调视图。 */
abstract class ProjectorPlacementScreen extends BlackGoldScreen {
    protected boolean fineTune;
    protected boolean dirty;

    ProjectorPlacementScreen(Component title, BlockPos pos) {
        super(title, pos);
    }

    @Override
    protected int boxH() {
        return fineTune ? 224 : 208;
    }

    protected void addPlacementControls(ProjectorPlacement device, float defaultHeight) {
        int x = boxX() + PAD, y = boxY();
        addRenderableWidget(new BlackGoldButton(x, y + boxH() - 29, BOX_W - 2 * PAD, 20,
                Component.translatable("gui.net_music_can_play_bili.frame." + (fineTune ? "back" : "adjust")),
                b -> { fineTune = !fineTune; rebuildWidgets(); }, TEXT_SECONDARY));
        if (!fineTune) {
            addRenderableWidget(new BlackGoldButton(x, y + 71, BOX_W - 2 * PAD, 22,
                    Component.translatable("gui.net_music_can_play_bili.frame.start"), b -> {
                        onSave();
                        ProjectorFrameSelection.begin(blockPos);
                    }, GOLD));
            return;
        }
        int row = y + 39;
        addAdjustment(row, 0, 360, device.getProjectionYaw(), 180, device::setProjectionYaw);
        addAdjustment(row + 25, -90, 90, device.getProjectionPitch(), 0, device::setProjectionPitch);
        addAdjustment(row + 50, -5, 5, device.getProjectionHeight(), defaultHeight, device::setProjectionHeight);
        addAdjustment(row + 75, -5, 5, device.getProjectionDistanceX(), 0, device::setProjectionDistanceX);
        addAdjustment(row + 100, -5, 5, device.getProjectionDistanceZ(), 0, device::setProjectionDistanceZ);
        addAdjustment(row + 125, 0.25F, 3, device.getProjectionScale(), 1, device::setProjectionScale);
    }

    private void addAdjustment(int y, float min, float max, float current, float reset, Consumer<Float> apply) {
        int x = boxX() + PAD + 54;
        ConfigSlider slider = addConfigSlider(x, y, Math.min(min, current), Math.max(max, current), current, value -> {
            if (Float.isFinite(value)) {
                apply.accept(value);
                dirty = true;
            }
        });
        addResetButton(x + SLIDER_W + VAL_W + 7, y, reset, slider);
    }

    /** 在主页显示已经框定的尺寸，便于关掉示例画面之后复核。 */
    protected void drawFrameSize(GuiGraphicsExtractor g, ProjectorPlacement device) {
        if (device == null) return;
        float h = Math.abs(device.getProjectionScale()) * ProjectionFrame.BASE_HEIGHT;
        Component size = device.getFrameAspect() > 0 ? Component.translatable("gui.net_music_can_play_bili.frame.dimensions",
                ConfigSlider.fmt(h * device.getFrameAspect()), ConfigSlider.fmt(h))
                : Component.translatable("gui.net_music_can_play_bili.frame.free_size");
        g.centeredText(font, size, boxX() + BOX_W / 2, boxY() + 163, TEXT_SECONDARY);
    }

    protected void drawAdjustmentLabels(GuiGraphicsExtractor g) {
        String[] labels = {"yaw", "pitch", "height", "x", "z", "scale"};
        for (int i = 0; i < labels.length; i++) {
            g.centeredText(font, Component.translatable("gui.net_music_can_play_bili.frame." + labels[i]),
                    boxX() + PAD + 25, boxY() + 45 + i * 25, TEXT_SECONDARY);
        }
    }
}
