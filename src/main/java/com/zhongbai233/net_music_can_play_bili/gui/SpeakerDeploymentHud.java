package com.zhongbai233.net_music_can_play_bili.gui;

import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.link.SpeakerPreset;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerDeploymentStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import org.jspecify.annotations.Nullable;

/** 从预设总览过渡到双侧 HUD，跟随服务端进度展示补位或完成选择。 */
public final class SpeakerDeploymentHud {
    /** 配置页、游戏侧栏和完成页共用同一张部署线框图。 */
    static final SpeakerDeploymentScene SCENE = new SpeakerDeploymentScene();
    /** 当前服务器下发的个人引导，跨维度时暂停显示。 */
    private static @Nullable SpeakerDeploymentStatus state;
    /** 刚从配置页开始时的单调时钟时间。 */
    private static long entered;
    /** 最近一次位图变化，用于声位强调与完成收尾。 */
    private static long changed;

    private SpeakerDeploymentHud() {}

    static Component text(String key, Object... args) {
        return Component.translatable("gui.net_music_can_play_bili.deploy." + key, args);
    }

    static @Nullable SpeakerPreset current(BlockPos pos) {
        var level = Minecraft.getInstance().level;
        return state != null && level != null && state.dimension().equals(level.dimension().identifier())
                        && state.source().equals(pos)
                ? SpeakerPreset.byId(state.preset())
                : null;
    }

    /** 应用服务器确认；旧声位重新变为空缺时恢复两侧 HUD。 */
    public static void accept(SpeakerDeploymentStatus packet) {
        Minecraft mc = Minecraft.getInstance();
        var screen = mc.screen instanceof SpeakerPresetScreen setup && setup.matches(packet) ? setup : null;
        if (packet.rejected()) {
            if (screen != null && screen.answers(packet))
                screen.rejected();
            return;
        }
        if (packet.preset().isEmpty()) {
            if (state != null && state.dimension().equals(packet.dimension()) && state.source().equals(packet.source()))
                state = null;
            if (screen != null)
                screen.stopped(packet);
            return;
        }
        var preset = SpeakerPreset.byId(packet.preset());
        if (preset == null || packet.mask() < 0 || (packet.mask() & ~preset.fullMask()) != 0
                || (packet.awaitingChoice() && packet.mask() != preset.fullMask()))
            return;
        boolean starting = screen != null && screen.answers(packet);
        boolean different = state == null || !packet.source().equals(state.source())
                || !packet.dimension().equals(state.dimension()) || !packet.preset().equals(state.preset());
        long now = Util.getMillis();
        if (starting || different)
            entered = starting ? now : now - 500;
        if (starting || different || state.mask() != packet.mask())
            changed = now;
        state = packet;
        if (starting)
            mc.setScreen(null);
    }

    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        state = null;
        SpeakerCalibrationScreen.clear();
    }

    /** 可操作界面只在游戏中打开，避开背包、聊天、载入和死亡界面。失去声位时立即让出鼠标。 */
    public static void tick(ClientTickEvent.Post event) {
        SpeakerCalibrationScreen.worldTick();
        if (SpeakerCalibrationScreen.active()) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || (state == null && !(mc.screen instanceof SpeakerDeploymentCompleteScreen))) {
            return;
        }
        boolean ready = state != null && state.awaitingChoice() && mc.player.isAlive()
                && state.dimension().equals(mc.level.dimension().identifier());
        if (mc.screen instanceof SpeakerDeploymentCompleteScreen complete) {
            if (!ready || !complete.matches(state)) {
                mc.setScreen(null);
            }
        } else if (ready && mc.screen == null && mc.getOverlay() == null && !mc.options.hideGui
                && Util.getMillis() - changed >= 360) {
            mc.setScreen(new SpeakerDeploymentCompleteScreen(state));
        }
    }

    /** 不抢占鼠标和移动输入，与原版放置方块共用准星。 */
    public static void render(RenderGuiEvent.Post event) {
        if (SpeakerCalibrationScreen.active()) {
            SpeakerCalibrationScreen.hud(event);
            return;
        }
        var mc = Minecraft.getInstance();
        if (state == null || mc.level == null || mc.screen != null || mc.options.hideGui
                || !state.dimension().equals(mc.level.dimension().identifier()))
            return;
        var preset = SpeakerPreset.byId(state.preset());
        if (preset == null)
            return;
        var g = event.getGuiGraphics();
        long now = Util.getMillis(), age = now - changed;
        if (state.mask() == preset.fullMask() && age >= 360)
            return;
        float elapsed = Math.clamp((now - entered) / 390f, 0, 1);
        float motion = 1 - (1 - elapsed) * (1 - elapsed) * (1 - elapsed);
        float closing = state.mask() == preset.fullMask() ? Math.clamp((age - 120) / 240f, 0, 1) : 0;
        draw(g, preset, state.mask(), motion, age, closing, false);
    }

    /** 同一清单从中央横排平移到左侧，同一场景缩到右侧；其他 HUD 区域留给世界。 */
    static void draw(
            GuiGraphicsExtractor g, SpeakerPreset preset, int mask, float t, long age, float closing, boolean preview) {
        var font = Minecraft.getInstance().font;
        int w = g.guiWidth(), h = g.guiHeight();
        int count = preset.size() + (preset.hasScreen ? 1 : 0);
        int columns = Math.min(count, preset == SpeakerPreset.AUDITORIUM ? 5 : 4), rows = (count + columns - 1) / columns;
        int baseWidth = Math.min(w - 12, 336), listWidth = Math.min(92, Math.max(56, w / 4));
        int rightWidth = Math.min(138, Math.max(68, w / 3)), right = w - rightWidth - 5;
        int listTop = h - 44 - rows * 12, listStart = (w - baseWidth) / 2;
        int left = 5 - Math.round(closing * (listWidth + 8)), rightShift = Math.round(closing * (rightWidth + 8));
        int miniHeight = Math.min(85, Math.max(42, rightWidth * 3 / 5));
        boolean needsScreen = preset.hasScreen && (mask & preset.screenBit()) == 0;
        int active = preview || mask == preset.fullMask() ? -1 : needsScreen ? preset.size() : preset.next(mask);
        int activeRow = preset.hasScreen ? (needsScreen ? 0 : active + 1) : active;
        int visible = Math.clamp((h - 32) / 11, 1, count);
        int first = Math.clamp(activeRow - visible / 2, 0, count - visible);
        int accent = !preview && age < 240 ? 0xFFFFE7B1 : 0xFFFFC565;
        if (t > 0) {
            int back = (Math.round(t * 222) << 24) | 0x1B2C2D;
            g.fill(left, 6, left + listWidth, 22 + visible * 11, back);
            g.fill(right + rightShift, 6, right + rightShift + rightWidth, 9 + miniHeight, back);
        }
        int figureX = Math.round(Mth.lerp(t, (w - baseWidth) / 2f, right + rightShift));
        int figureY = Math.round(Mth.lerp(t, 33, 8));
        int figureW = Math.round(Mth.lerp(t, baseWidth, rightWidth));
        int figureH = Math.round(Mth.lerp(t, Math.max(30, listTop - 51), miniHeight));
        SCENE.draw(g, preset, mask, active, accent, figureX, figureY, figureW, figureH);
        int headingY = Math.round(Mth.lerp(t, listTop - 12, 10));
        Component heading = preview ? (preset.hasScreen ? text("required_cinema", preset.size()) : text("required", count))
                : text("progress", Integer.bitCount(mask), count);
        g.centeredText(font, heading, Math.round(Mth.lerp(t, w / 2f, left + listWidth / 2f)), headingY, 0xFFE8D7AE);
        for (int i = 0; i < count; i++) {
            if (t > .65f && (i < first || i >= first + visible)) continue;
            int slot = preset.hasScreen ? (i == 0 ? preset.size() : i - 1) : i;
            int rowSize = Math.min(columns, count - (i / columns) * columns);
            float origin = listStart + (i % columns + .5f) * baseWidth / rowSize;
            int x = Math.round(Mth.lerp(t, origin, left + listWidth / 2f));
            int y = Math.round(Mth.lerp(t, listTop + (i / columns) * 12, 23 + (i - first) * 11));
            boolean done = (mask & (1 << slot)) != 0;
            if (slot == active && t > .65f)
                g.fill(x - listWidth / 2 + 2, y - 1, x + listWidth / 2 - 2, y + 9, 0xC05B513B);
            var label = role(preset, slot);
            int allowed = Math.round(Mth.lerp(t, baseWidth / columns - 4, listWidth - 15));
            var shortLabel = BlackGoldUi.ellipsize(font, label.getString(), Math.max(12, allowed));
            g.centeredText(font, shortLabel, x + (preview ? 0 : 3), y,
                    done ? 0xFFACD9B5
                            : slot == active ? accent
                                          : 0xFFDDDCD3);
            if (!preview && t > .65f)
                g.text(font, done ? "✓" : slot == active ? "›" : "·", left + 3, y, done ? 0xFFA9D7AF : accent);
        }
        if (active >= 0 && t > .55f) {
            int x = right + rightShift, y = 9 + miniHeight;
            String code = needsScreen ? "screen" : preset == SpeakerPreset.PARK ? "mono" : SpeakerBlockEntity.CH_NAMES[preset.channel(active)];
            var lines = font.split(text("hint." + code), rightWidth - 10);
            g.fill(x, y, x + rightWidth, y + 18 + lines.size() * 10, 0xE61B2C2D);
            g.text(font, BlackGoldUi.ellipsize(font, role(preset, active).getString(), rightWidth - 8), x + 4, y + 3,
                    accent);
            int ty = y + 16;
            for (var line : lines) {
                g.text(font, line, x + 4, ty, 0xFFF2EDDF);
                ty += 10;
            }
        }
    }

    /** 清单中每个公共广播点有独立编号，声道设置一致。 */
    private static Component role(SpeakerPreset preset, int slot) {
        if (preset.hasScreen && slot == preset.size()) return text("screen");
        if (preset == SpeakerPreset.AUDITORIUM && preset.copies(slot) > 1)
            return text("array_slot", SpeakerBlockEntity.CH_NAMES[preset.channel(slot)], preset.occurrence(slot), preset.copies(slot));
        return preset == SpeakerPreset.PARK ? text("park_slot", slot + 1)
                                            : SpeakerRoomWidget.label(preset.channel(slot));
    }
}
