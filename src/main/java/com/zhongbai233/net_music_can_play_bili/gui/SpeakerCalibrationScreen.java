package com.zhongbai233.net_music_can_play_bili.gui;

import com.zhongbai233.net_music_can_play_bili.NetMusicCanPlayBili;
import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.client.audio.ClientAudioOutputRegistry;
import com.zhongbai233.net_music_can_play_bili.link.SpeakerPreset;
import com.zhongbai233.net_music_can_play_bili.media.audio.SeatCalibration;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerCalibrationRequest;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerCalibrationRequest.Action;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerCalibrationStatus;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import net.minecraft.world.InteractionHand;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

/** 选座时交还移动与视角，确认后在原座位对比实际世界声源。临时试听只影响当前客户端。 */
public final class SpeakerCalibrationScreen extends Screen {
    private enum Step { STARTING, WALK, MEASURING, REVIEW, SAVING, MESSAGE }
    private static SpeakerCalibrationScreen active;
    private final UUID token = UUID.randomUUID();
    private final Identifier dimension;
    private final BlockPos source;
    private final SpeakerPreset preset;
    private final List<SoundInstance> sounds = new ArrayList<>();
    private SpeakerCalibrationStatus report;
    private SeatCalibrationPlan plan;
    private Step step = Step.STARTING;
    private String message;
    private int selected;
    private boolean alignTime = true;
    private boolean calibrated, cycling, waitForRelease = true;
    private long nextTone;
    private final long opened = Util.getMillis();

    private SpeakerCalibrationScreen(Identifier dimension, BlockPos source, SpeakerPreset preset) {
        super(text("title"));
        this.dimension = dimension;
        this.source = source.immutable();
        this.preset = preset;
    }

    static Component text(String key, Object... args) {
        return Component.translatable("gui.net_music_can_play_bili.calibration." + key, args);
    }

    static void begin(Identifier dimension, BlockPos source, SpeakerPreset preset) {
        var mc = Minecraft.getInstance();
        if (active != null || mc.getConnection() == null) return;
        active = new SpeakerCalibrationScreen(dimension, source, preset);
        mc.setScreen(active);
        active.send(Action.BEGIN);
    }

    private void send(Action action) {
        var connection = minecraft.getConnection();
        if (connection != null) connection.send(new SpeakerCalibrationRequest(token, dimension, source, preset.id, action));
    }

    public static void accept(SpeakerCalibrationStatus status) {
        var s = active;
        if (s == null || !s.token.equals(status.token())) return;
        var mc = s.minecraft;
        if (mc.level == null || !s.dimension.equals(mc.level.dimension().identifier())) return;
        switch (status.stage()) {
            case WALK -> {
                s.step = Step.WALK;
                mc.setScreen(null);
            }
            case REVIEW -> {
                s.report = status;
                s.plan = new SeatCalibrationPlan(status);
                s.step = Step.REVIEW;
                s.setMix(false);
                mc.setScreen(s);
            }
            case SAVED, RESET -> {
                s.closeSession(false);
                mc.gui.setOverlayMessage(text(status.stage() == SpeakerCalibrationStatus.Stage.RESET ? "cleared" : "saved"), false);
            }
            default -> {
                s.stopSounds();
                ClientAudioOutputRegistry.clearSeatPreview();
                s.step = Step.MESSAGE;
                s.message = status.stage().name().toLowerCase(Locale.ROOT);
                if (mc.screen == null || mc.screen == s) {
                    if (mc.screen == s) s.rebuildWidgets(); else mc.setScreen(s);
                } else {
                    s.closeSession(false);
                    mc.gui.setOverlayMessage(text(s.message), false);
                }
            }
        }
    }

    static boolean active() { return active != null; }
    static void clear() {
        if (active == null) return;
        active.stopSounds();
        ClientAudioOutputRegistry.clearSeatPreview();
        active = null;
    }
    static void worldTick() {
        var s = active;
        if (s == null) return;
        var mc = s.minecraft;
        if (mc.level == null || mc.player == null || !mc.player.isAlive()
                || !s.dimension.equals(mc.level.dimension().identifier())) {
            s.closeSession(true);
        } else if (s.step == Step.WALK && !mc.options.keyUse.isDown()) {
            s.waitForRelease = false;
        } else if (s.step == Step.STARTING && Util.getMillis() - s.opened > 15000) {
            s.closeSession(true);
            mc.gui.setOverlayMessage(text("expired"), false);
        }
    }

    public static void use(InputEvent.InteractionKeyMappingTriggered event) {
        var s = active;
        if (s == null || s.minecraft.screen != null || !event.isUseItem()) return;
        if (s.step != Step.WALK && s.step != Step.MEASURING) return;
        event.setCanceled(true);
        event.setSwingHand(false);
        if (s.step != Step.WALK || s.waitForRelease || event.getHand() != InteractionHand.MAIN_HAND) return;
        if (s.minecraft.player.isShiftKeyDown()) s.closeSession(true);
        else {
            s.step = Step.MEASURING;
            s.send(Action.MEASURE);
        }
    }

    static void hud(RenderGuiEvent.Post event) {
        var s = active;
        if (s == null || s.minecraft.screen != null || s.minecraft.options.hideGui) return;
        var mc = s.minecraft;
        var g = event.getGuiGraphics();
        Component hint = s.step == Step.MEASURING ? text("measuring")
                : text("walk", mc.options.keyUse.getTranslatedKeyMessage(), mc.options.keyShift.getTranslatedKeyMessage());
        var lines = mc.font.split(hint, Math.min(340, g.guiWidth() - 16));
        int y = 9;
        for (var line : lines) {
            int half = mc.font.width(line) / 2 + 5;
            g.fill(g.guiWidth() / 2 - half, y - 2, g.guiWidth() / 2 + half, y + 10, 0xD31C2929);
            g.centeredText(mc.font, line, g.guiWidth() / 2, y, 0xFFFFD78C);
            y += 12;
        }
    }

    private void closeSession(boolean cancel) {
        if (active != this) return;
        if (cancel) send(Action.CANCEL);
        clear();
        if (minecraft.screen == this) minecraft.setScreen(null);
    }

    @Override public void onClose() { closeSession(true); }
    @Override public void removed() {
        if (active == this && step != Step.WALK) {
            send(Action.CANCEL);
            clear();
        }
        super.removed();
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean isInGameUi() { return true; }

    @Override protected void init() {
        if (step != Step.REVIEW && step != Step.SAVING) {
            button(width / 2 - 48, bottom() - 28, 96, Component.translatable("gui.back"), this::onClose, true);
            return;
        }
        int panel = Math.min(348, width - 12), left = (width - panel) / 2;
        int cell = panel / 4, grid = gridY();
        for (int ch = 0; ch < SeatCalibration.CHANNELS; ch++) {
            final int channel = ch;
            var group = report.outputs().stream().filter(o -> o.channel() == channel).toList();
            String trim = group.stream().filter(o -> o.condition() == SeatCalibration.Condition.OK).findFirst()
                    .map(o -> db(o.proposedDb())).orElse("—");
            boolean warning = group.stream().anyMatch(o -> o.condition() != SeatCalibration.Condition.OK);
            var label = Component.literal((ch == selected ? "› " : "") + SpeakerBlockEntity.CH_NAMES[ch] + "  " + trim
                    + (warning ? " !" : ""));
            button(left + (ch % 4) * cell, grid + (ch / 4) * 19, cell - 2, label, () -> {
                        selected = channel;
                        cycling = false;
                        audition();
                        rebuildWidgets();
                    }, true).setTooltip(Tooltip.create(SpeakerRoomWidget.label(ch)));
        }
        int w = panel / 3, y = bottom() - 49;
        int previewWidth = panel / 4;
        button(left, y, previewWidth - 2, text("original"), () -> compare(false), true);
        button(left + previewWidth, y, previewWidth - 2, text("adjusted"), () -> compare(true), true);
        button(left + 2 * previewWidth, y, previewWidth - 2, text(alignTime ? "align_time" : "keep_time"), () -> {
            alignTime = !alignTime;
            compare(true);
            rebuildWidgets();
        }, report.canApply());
        button(left + 3 * previewWidth, y, previewWidth - 2, text(cycling ? "stop_cycle" : "cycle"), this::toggleCycle, true);
        y += 21;
        button(left, y, w - 2, Component.translatable("gui.cancel"), this::onClose, true);
        button(left + w, y, w - 2, text("reset"), () -> commit(Action.RESET),
                report.outputs().stream().anyMatch(o -> o.savedDb() != 0 || o.savedDelayMicros() != 0));
        button(left + 2*w, y, w - 2, text("apply"), () -> commit(alignTime ? Action.APPLY_TIME : Action.APPLY), report.canApply());
    }

    private BlackGoldButton button(int x, int y, int w, Component label, Runnable action, boolean enabled) {
        var b = addRenderableWidget(new BlackGoldButton(x, y, w, 17, label, ignored -> action.run(), BlackGoldScreen.GOLD) {
            @Override public void playDownSound(SoundManager sounds) {
                // 声位试听的起音保持在实际音箱方位。
            }
        });
        b.active = enabled && step != Step.SAVING;
        return b;
    }
    private int top() { return Math.max(0, (height - 290) / 2); }
    private int bottom() { return height - top(); }
    private int gridY() { return top() + Math.min(36, Math.max(28, height / 7)); }

    private void compare(boolean adjusted) {
        setMix(adjusted);
        audition();
    }
    private void setMix(boolean adjusted) {
        calibrated = adjusted;
        var outputs = new HashMap<BlockPos, SeatCalibration.Output>();
        for (var o : report.outputs()) outputs.put(BlockPos.of(o.pos()), o);
        ClientAudioOutputRegistry.previewSeatCalibration(source, outputs, adjusted, alignTime);
    }
    private void commit(Action action) {
        stopSounds();
        step = Step.SAVING;
        rebuildWidgets();
        send(action);
    }
    private void toggleCycle() {
        if (cycling) stopSounds();
        else {
            selected = 0;
            cycling = true;
            audition();
        }
        rebuildWidgets();
    }
    @Override public void tick() {
        if (cycling && Util.getMillis() >= nextTone) {
            if (++selected >= SeatCalibration.CHANNELS) {
                selected = SeatCalibration.CHANNELS - 1;
                stopSounds();
            } else audition();
            rebuildWidgets();
        }
    }

    private void stopSounds() {
        cycling = false;
        sounds.forEach(minecraft.getSoundManager()::stop);
        sounds.clear();
    }

    /** MC 的单声道校验音锚定到实际方块中心，距离和阵列振幅已按参考座计算。 */
    private void audition() {
        sounds.forEach(minecraft.getSoundManager()::stop);
        sounds.clear();
        int longestArrival = 0;
        String sample = selected == SeatCalibration.LFE ? "speaker_test_bass" : "speaker_test_noise";
        for (var o : report.outputs()) {
            if (o.channel() != selected) continue;
            float level = calibrated ? o.calibratedLevel() : o.originalLevel();
            if (level <= 0) continue;
            var p = BlockPos.of(o.pos()).getCenter();
            int offset = !calibrated ? 0 : alignTime ? o.proposedDelayMicros() : o.savedDelayMicros();
            int arrival = SeatCalibration.flightMicrosFor(p.distanceTo(report.seat())) + offset;
            var sound = new SeatCalibrationTone(Identifier.fromNamespaceAndPath(NetMusicCanPlayBili.MODID, sample),
                    level * .5f, p, arrival);
            longestArrival = Math.max(longestArrival, arrival);
            minecraft.getSoundManager().play(sound);
            sounds.add(sound);
        }
        nextTone = Util.getMillis() + 1050 + longestArrival / 1000;
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        g.fill(0, 0, width, height, 0xEB172529);
        int panel = Math.min(348, width - 12), left = (width - panel) / 2;
        g.fill(left - 4, top() + 2, left + panel + 4, bottom() - 4, 0xFF1E3032);
        g.centeredText(font, title, width / 2, top() + 7, 0xFFFFD78C);
        if (report == null || step == Step.MESSAGE) {
            var lines = font.split(text(step == Step.MESSAGE ? message : "starting"), width - 28);
            int y = height / 2 - lines.size() * 5;
            for (var line : lines) {
                g.centeredText(font, line, width / 2, y, 0xFFE3E8DC);
                y += 12;
            }
        } else {
            int x = (width - Math.min(348, width - 12)) / 2 + 3;
            int y = gridY() + 59;
            var seat = BlockPos.containing(report.seat());
            g.centeredText(font, text("seat", seat.toShortString()), width / 2, gridY() - 13, 0xFFC5D4D0);
            g.text(font, text("channel", SpeakerRoomWidget.label(selected), text(calibrated ? "adjusted" : "original")),
                    x, y, 0xFFFFD78C);
            y += 13;
            for (var o : report.outputs()) {
                if (o.channel() != selected) continue;
                boolean ok = o.condition() == SeatCalibration.Condition.OK;
                Component note = Component.empty();
                if (!ok) note = text(o.condition() == SeatCalibration.Condition.UNAVAILABLE ? "missing_path"
                        : o.condition().name().toLowerCase(Locale.ROOT));
                else if (o.proposedDirection() != 0) note = text("aim_at_seat");
                var row = text("row", BlockPos.of(o.pos()).toShortString(), db(o.savedDb()), db(o.proposedDb()),
                        String.format(Locale.ROOT, "%.1f", (alignTime ? o.proposedDelayMicros() : o.savedDelayMicros()) / 1000.0), note);
                for (var line : font.split(row, panel - 8)) {
                    g.text(font, line, x, y, ok ? 0xFFD4E3DF : 0xFFFFB184);
                    y += 11;
                }
            }
            String hint = step == Step.SAVING ? "saving" : !report.canApply() ? "insufficient" : "preview_hint";
            int helpY = bottom() - 62;
            int planHeight = helpY - y - 18;
            if (planHeight >= 25) {
                g.centeredText(font, text("plan"), width / 2, y + 2, 0xFFA9C8BB);
                plan.draw(g, left + 4, y + 13, panel - 8, planHeight, selected);
            }
            if (y + 10 <= bottom() - 52) g.centeredText(font, text(hint), width / 2, helpY, 0xFFC5D4D0);
        }
        super.extractRenderState(g, mx, my, partial);
    }
    static String db(float value) { return String.format(Locale.ROOT, "%+.1f", value); }
}
