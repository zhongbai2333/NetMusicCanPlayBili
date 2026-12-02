package com.zhongbai233.net_music_can_play_bili.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/** 音响设置与部署指导共用的线框声位图。X 指向听者右侧，负 Z 指向银幕。 */
final class SpeakerRoomWireframe {
    /** 绕听音位观察的水平角和仰角。 */
    private double yaw, pitch;
    /** 投影中心和每个房间单位占用的 GUI 像素数。 */
    private double centerX, centerY, unit;
    /** 每次改变视角时计算一次，供整帧的线条和交互命中共用。 */
    private double sinYaw, cosYaw, sinPitch, cosPitch;

    SpeakerRoomWireframe() {
        resetView();
    }

    void resetView() {
        setAngles(-0.28, 0.56);
    }

    void overheadView() {
        setAngles(0, Math.PI / 2);
    }

    void drag(double dx, double dy) {
        setAngles(yaw - dx * 0.015, Math.clamp(pitch + dy * 0.012, 0.12, Math.PI / 2));
    }

    private void setAngles(double yaw, double pitch) {
        this.yaw = yaw;
        this.pitch = pitch;
        sinYaw = Math.sin(yaw);
        cosYaw = Math.cos(yaw);
        sinPitch = Math.sin(pitch);
        cosPitch = Math.cos(pitch);
    }

    void frame(double centerX, double centerY, double unit) {
        this.centerX = centerX;
        this.centerY = centerY;
        this.unit = unit;
    }

    Vec3 project(double x, double y, double z) {
        double side = x * cosYaw - z * sinYaw;
        double depth = x * sinYaw + z * cosYaw;
        double elevation = y - 0.43;
        return new Vec3(centerX + side * unit, centerY + (depth * sinPitch - elevation * cosPitch) * unit,
                depth * cosPitch + elevation * sinPitch);
    }

    /** 网格、银幕和面朝前方的听者随同一视角旋转。小图只保留银幕轮廓。 */
    void drawRoom(GuiGraphicsExtractor g, boolean labelScreen) {
        drawRoom(g, labelScreen, 0xFF92B4B0, false);
    }

    /** 银幕轮廓可随部署进度变色，已绑定时在右上角画勾。 */
    void drawRoom(GuiGraphicsExtractor g, boolean labelScreen, int screenColor, boolean screenReady) {
        for (int i = -2; i <= 2; i++) {
            double c = i * 0.55;
            line(g, project(c, 0, -1.1), project(c, 0, 1.1), 0xFF353E40);
            line(g, project(-1.1, 0, c), project(1.1, 0, c), 0xFF353E40);
        }
        var a = project(-0.63, 0.28, -1.09);
        var b = project(0.63, 0.28, -1.09);
        var c = project(0.63, 0.72, -1.09);
        var d = project(-0.63, 0.72, -1.09);
        line(g, a, b, screenColor);
        line(g, b, c, screenColor);
        line(g, c, d, screenColor);
        line(g, d, a, screenColor);
        if (screenReady) {
            line(g, c.add(-3, 0, 0), c.add(-1, 2, 0), screenColor);
            line(g, c.add(-1, 2, 0), c.add(3, -3, 0), screenColor);
        }
        if (labelScreen) {
            var screen = project(0, 0.5, -1.09);
            g.centeredText(Minecraft.getInstance().font, Component.translatable("gui.net_music_can_play_bili.speaker.screen"),
                    (int) screen.x, (int) screen.y - 3, 0xFFC0D3D2);
        }
        var head = project(0, 0.36, 0.08);
        line(g, project(0, 0.06, 0.08), head, 0xFFD1C1A0);
        g.fill((int) head.x - 3, (int) head.y - 3, (int) head.x + 4, (int) head.y + 3, 0xFFDED4BE);
        var nose = project(0, 0.29, -0.24);
        line(g, project(-0.10, 0.29, 0.03), nose, 0xFFFFD17B);
        line(g, project(0.10, 0.29, 0.03), nose, 0xFFFFD17B);
    }

    /** 顶部声道落向地面的虚线，让高度在斜视图中可读。 */
    void drawHeight(GuiGraphicsExtractor g, Vec3 seat, Vec3 projected) {
        var floor = project(seat.x, 0, seat.z);
        for (int i = 0; i < 6; i += 2) {
            line(g, projected.lerp(floor, i / 6.0), projected.lerp(floor, (i + 1) / 6.0), 0xFF4C797B);
        }
    }

    /** 普通声位用方块，顶部声位用菱形。填实的中心表示已分配。 */
    static void marker(GuiGraphicsExtractor g, int x, int y, int radius, boolean ceiling, boolean filled, int color) {
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(x, y);
        if (ceiling) {
            pose.rotate((float) Math.PI / 4);
        }
        g.fill(-radius, -radius, radius + 1, radius + 1, 0xFF202629);
        if (filled) {
            g.outline(-radius, -radius, radius * 2 + 1, radius * 2 + 1, color);
            int core = radius / 2;
            g.fill(-core, -core, core + 1, core + 1, color);
        } else {
            g.horizontalLine(-radius, -1, -radius, color);
            g.horizontalLine(1, radius, -radius, color);
            g.horizontalLine(-radius, -1, radius, color);
            g.horizontalLine(1, radius, radius, color);
            g.verticalLine(-radius, -radius + 1, radius - 1, color);
            g.verticalLine(radius, -radius + 1, radius - 1, color);
        }
        pose.popMatrix();
    }

    private static void line(GuiGraphicsExtractor g, Vec3 a, Vec3 b, int color) {
        double dx = b.x - a.x, dy = b.y - a.y;
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate((float) a.x, (float) a.y);
        pose.rotate((float) Math.atan2(dy, dx));
        g.fill(0, 0, Math.max(1, (int) Math.ceil(Math.hypot(dx, dy))), 1, color);
        pose.popMatrix();
    }
}
