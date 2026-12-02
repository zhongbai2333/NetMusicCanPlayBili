package com.zhongbai233.net_music_can_play_bili.gui;

import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.link.SpeakerPreset;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.phys.Vec3;

/** 预设总览、放置侧栏和完成页共用的线框图。室内声位与单台音响设置采用相同的坐标和视角。 */
final class SpeakerDeploymentScene {
    /** 保持与单台配置和试听一致的声位和观察方向。 */
    private final SpeakerRoomLayout layout = new SpeakerRoomLayout();
    private final SpeakerRoomWireframe diagram = new SpeakerRoomWireframe();

    /** 在当前面板范围内绘制预设与部署进度。 */
    void draw(GuiGraphicsExtractor g, SpeakerPreset preset, int mask, int active, int accent,
            int x, int y, int width, int height) {
        if (width <= 0 || height <= 0) {
            return;
        }
        g.enableScissor(x, y, x + width, y + height);
        if (preset == SpeakerPreset.PARK) {
            drawBroadcast(g, preset, mask, active, accent, x, y, width, height);
        } else {
            drawListeningRoom(g, preset, mask, active, accent, x, y, width, height);
        }
        g.disableScissor();
    }

    private void drawListeningRoom(GuiGraphicsExtractor g, SpeakerPreset preset, int mask, int active, int accent,
            int x, int y, int width, int height) {
        double unit = Math.max(1, Math.min((width - 14) / 2.9, (height - 10) / 2.25));
        diagram.frame(x + width / 2.0, y + height / 2.0, unit);
        boolean ready = (mask & preset.screenBit()) != 0;
        int screenColor = preset.hasScreen && active == preset.size() ? accent : ready ? 0xFFACD9B5 : 0xFF92B4B0;
        diagram.drawRoom(g, unit >= 30, screenColor, ready);
        int radius = Math.clamp((int) Math.round(unit / 12), 2, preset == SpeakerPreset.AUDITORIUM ? 3 : 4);
        for (int i = 0; i < preset.size(); i++) {
            int channel = preset.channel(i);
            if (channel >= SpeakerBlockEntity.CH_LTF) {
                var seat = seat(preset, i);
                diagram.drawHeight(g, seat, diagram.project(seat.x, seat.y, seat.z));
            }
        }
        // 当前声位最后绘制，前后声位在紧凑侧栏内重叠时仍能读出指示框。
        for (int i = 0; i < preset.size(); i++) {
            if (i != active) {
                drawSeat(g, preset, i, mask, false, accent, radius);
            }
        }
        if (active >= 0 && active < preset.size()) {
            drawSeat(g, preset, active, mask, true, accent, radius);
        }
    }

    private void drawSeat(GuiGraphicsExtractor g, SpeakerPreset preset, int slot, int mask,
            boolean active, int accent, int radius) {
        int channel = preset.channel(slot);
        Vec3 seat = seat(preset, slot);
        var p = diagram.project(seat.x, seat.y, seat.z);
        drawMarker(g, (int) Math.round(p.x), (int) Math.round(p.y), radius, channel >= SpeakerBlockEntity.CH_LTF,
                (mask & (1 << slot)) != 0, active, accent);
    }

    /** 大厅沿侧墙和顶部从前向后成对布置，后墙两对从外向内。 */
    Vec3 seat(SpeakerPreset preset, int slot) {
        int channel = preset.channel(slot);
        Vec3 base = layout.seat(channel);
        if (preset != SpeakerPreset.AUDITORIUM) return base;
        int row = preset.occurrence(slot) - 1;
        return switch (channel) {
            case SpeakerBlockEntity.CH_L, SpeakerBlockEntity.CH_C, SpeakerBlockEntity.CH_R ->
                    new Vec3(Math.signum(base.x) * 0.55, 0.40, -1.06);
            case SpeakerBlockEntity.CH_LS, SpeakerBlockEntity.CH_RS ->
                    new Vec3(base.x, 0.24, -0.72 + row * 0.48);
            case SpeakerBlockEntity.CH_LRS, SpeakerBlockEntity.CH_RRS ->
                    new Vec3(Math.copySign(row == 0 ? 0.84 : 0.32, base.x), 0.24, 1.0);
            case SpeakerBlockEntity.CH_LTF, SpeakerBlockEntity.CH_RTF ->
                    new Vec3(base.x, base.y, -0.78 + row * 0.52);
            case SpeakerBlockEntity.CH_LTR, SpeakerBlockEntity.CH_RTR ->
                    new Vec3(base.x, base.y, 0.26 + row * 0.52);
            default -> base;
        };
    }

    /** 广播点都接收同一份节目。用一进四出的连接示意表示，无需给每台指定方向。 */
    private static void drawBroadcast(GuiGraphicsExtractor g, SpeakerPreset preset, int mask, int active, int accent,
            int x, int y, int width, int height) {
        int center = x + width / 2;
        int span = Math.max(2, Math.min(width - 18, 144)), left = center - span / 2;
        int busY = y + height / 2, speakerY = busY + Math.min(12, height / 5);
        var font = Minecraft.getInstance().font;
        g.centeredText(font, SpeakerDeploymentHud.text("full_mix"), center, busY - 16, 0xFFC0D3D2);
        g.verticalLine(center, busY - 6, busY, 0xFF92B4B0);
        g.horizontalLine(left, left + span, busY, 0xFF92B4B0);
        int radius = width >= 110 ? 4 : 2;
        for (int i = 0; i < preset.size(); i++) {
            int px = left + Math.round(i * span / (float) (preset.size() - 1));
            g.verticalLine(px, busY, speakerY, 0xFF92B4B0);
            drawMarker(g, px, speakerY, radius, false, (mask & (1 << i)) != 0, i == active, accent);
            if (speakerY + radius + 13 < y + height) {
                g.centeredText(font, Integer.toString(i + 1), px, speakerY + radius + 4, 0xFFC0D3D2);
            }
        }
    }

    private static void drawMarker(GuiGraphicsExtractor g, int x, int y, int radius, boolean ceiling,
            boolean done, boolean active, int accent) {
        int color = active ? accent : ceiling ? 0xFF83C8CD : 0xFFD5BB88;
        SpeakerRoomWireframe.marker(g, x, y, radius, ceiling, done, color);
        if (active) {
            int outer = radius + 3;
            g.outline(x - outer, y - outer, 2 * outer + 1, 2 * outer + 1, accent);
        }
    }
}
