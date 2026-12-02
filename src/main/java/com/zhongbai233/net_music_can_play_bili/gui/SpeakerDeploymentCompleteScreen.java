package com.zhongbai233.net_music_can_play_bili.gui;

import com.zhongbai233.net_music_can_play_bili.link.SpeakerPreset;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerDeploymentChoice;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerDeploymentStatus;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.util.FormattedCharSequence;

/** 在游戏画面上展示整套已配好的音响，让玩家选择是否继续接收补位提醒。 */
final class SpeakerDeploymentCompleteScreen extends Screen {
    /** 这次完成的音源、维度和预设，用来识别晚到的进度变化。 */
    private final SpeakerDeploymentStatus completed;
    /** 决定完成页展示的声位或广播点。 */
    private final SpeakerPreset preset;
    /** 两个可键盘聚焦的原生按钮，提交期间一起禁用。 */
    private BlackGoldButton keepButton;
    /** 结束个人指导，仍然保留方块的配置。 */
    private BlackGoldButton endButton;
    /** 按窗口宽度排版的保留说明。 */
    private List<FormattedCharSequence> keepLines;
    /** 按窗口宽度排版的结束说明。 */
    private List<FormattedCharSequence> endLines;
    /** 已经发出选择，等待服务端更新。 */
    private boolean waiting;
    /** 连接不可用时，在原页允许重试。 */
    private boolean failed;

    /** 仅为服务端已经确认全部就绪的清单创建此页。 */
    SpeakerDeploymentCompleteScreen(SpeakerDeploymentStatus completed) {
        this(completed, Objects.requireNonNull(SpeakerPreset.byId(completed.preset())));
    }

    private SpeakerDeploymentCompleteScreen(SpeakerDeploymentStatus completed, SpeakerPreset preset) {
        super(SpeakerDeploymentHud.text(preset.hasScreen ? "complete_cinema" : "complete", preset.size()));
        this.completed = completed;
        this.preset = preset;
    }

    /** 声位被拆掉或玩家改选了预设时，由 HUD 撤下过期的完成页。 */
    boolean matches(SpeakerDeploymentStatus status) {
        return completed.dimension().equals(status.dimension()) && completed.source().equals(status.source())
                && completed.preset().equals(status.preset());
    }

    @Override
    protected void init() {
        int buttonWidth = Math.max(1, Math.min(136, (width - 24) / 2));
        keepLines = font.split(SpeakerDeploymentHud.text("keep_hint"), buttonWidth);
        endLines = font.split(SpeakerDeploymentHud.text("end_hint"), buttonWidth);
        int hintHeight = Math.max(keepLines.size(), endLines.size()) * font.lineHeight;
        int y = Math.min(height / 2 + 45, height - hintHeight - 44);
        keepButton = addRenderableWidget(new BlackGoldButton(width / 2 - buttonWidth - 4, y, buttonWidth, 20,
                SpeakerDeploymentHud.text("keep"), b -> choose(true), BlackGoldScreen.GOLD));
        endButton = addRenderableWidget(new BlackGoldButton(width / 2 + 4, y, buttonWidth, 20,
                SpeakerDeploymentHud.text("stop"), b -> choose(false), BlackGoldScreen.GOLD));
        keepButton.active = endButton.active = !waiting;
        if (preset.supportsSeatCalibration()) {
            var calibrate = addRenderableWidget(new BlackGoldButton(width / 2 - buttonWidth / 2,
                    Math.min(height - 22, y + 30 + hintHeight), buttonWidth, 18,
                    SpeakerCalibrationScreen.text("title"), b -> {
                        if (!waiting) SpeakerCalibrationScreen.begin(completed.dimension(), completed.source(), preset);
                    }, BlackGoldScreen.GOLD));
            calibrate.active = !waiting;
        }
    }

    /** 提交后等服务器确认，途中若拆掉音响则自然回到缺位引导。 */
    private void choose(boolean keep) {
        if (waiting) {
            return;
        }
        var connection = minecraft.getConnection();
        if (connection == null) {
            failed = true;
            return;
        }
        waiting = true;
        failed = false;
        keepButton.active = endButton.active = false;
        connection.send(new SpeakerDeploymentChoice(completed.dimension(), completed.source(), completed.preset(), keep,
                ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE)));
    }

    @Override
    public void onClose() {
        choose(true);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean isInGameUi() {
        return true;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        int y = keepButton.getY(), top = Math.max(6, y - 124);
        g.centeredText(font, getTitle(), width / 2, top, 0xFFFFD78C);
        g.centeredText(font, SpeakerDeploymentHud.text("preset." + preset.id), width / 2, top + 14, 0xFFE3E8DC);
        SpeakerDeploymentHud.SCENE.draw(g, preset, preset.fullMask(), -1, BlackGoldScreen.GOLD,
                8, top + 27, width - 16, y - top - 31);
        super.extractRenderState(g, mx, my, partial);
        drawHint(g, keepButton, keepLines);
        drawHint(g, endButton, endLines);
        if (waiting || failed) {
            g.centeredText(font, SpeakerDeploymentHud.text(waiting ? "saving" : "retry_choice"),
                    width / 2, height - 13, waiting ? 0xFFFFD78C : 0xFFFFB49E);
        }
    }

    /** 将后果说明放在对应按钮下方，随中英文或窗口缩放换行。 */
    private void drawHint(GuiGraphicsExtractor g, BlackGoldButton button, List<FormattedCharSequence> lines) {
        int x = button.getX() + button.getWidth() / 2;
        int y = button.getBottom() + 5;
        for (var line : lines) {
            g.centeredText(font, line, x, y, 0xFFE3E8DC);
            y += font.lineHeight;
        }
    }
}
