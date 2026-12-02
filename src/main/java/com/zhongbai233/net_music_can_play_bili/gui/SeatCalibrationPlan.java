package com.zhongbai233.net_music_can_play_bili.gui;

import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerCalibrationStatus;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** 以参考座为原点、前三只音箱的中心为前方，绘制实际摆位的俯视图。 */
final class SeatCalibrationPlan {
    private record Point(double x, double y, int channel) {}
    private final List<Point> speakers = new ArrayList<>();
    private double minX, minY, maxX, maxY;

    SeatCalibrationPlan(SpeakerCalibrationStatus report) {
        Vec3 seat = report.seat(), frontSum = Vec3.ZERO;
        for (var o : report.outputs()) {
            if (o.channel() <= SpeakerBlockEntity.CH_C)
                frontSum = frontSum.add(BlockPos.of(o.pos()).getCenter().subtract(seat));
        }
        var forward = new Vec3(frontSum.x, 0, frontSum.z).normalize();
        if (forward.lengthSqr() == 0) forward = new Vec3(0, 0, -1);
        for (var o : report.outputs()) {
            var d = BlockPos.of(o.pos()).getCenter().subtract(seat);
            double x = -forward.z * d.x + forward.x * d.z;
            double y = -forward.x * d.x - forward.z * d.z;
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
            speakers.add(new Point(x, y, o.channel()));
        }
    }

    void draw(GuiGraphicsExtractor g, int left, int top, int width, int height, int selected) {
        double scale = Math.min((width - 12) / Math.max(1, maxX - minX), (height - 10) / Math.max(1, maxY - minY));
        double ox = left + width / 2d - (minX + maxX) * scale / 2;
        double oy = top + height / 2d - (minY + maxY) * scale / 2;
        g.fill(left, top, left + width, top + height, 0xFF172326);
        // 高亮声道后画，在顶置音箱与地面音箱平面投影重合时仍可辨认。
        for (int pass = 0; pass < 2; pass++) {
            for (var p : speakers) {
                boolean active = p.channel == selected;
                if (active != (pass == 1)) continue;
                int x = (int) Math.round(ox + p.x * scale), y = (int) Math.round(oy + p.y * scale);
                int r = active ? 3 : 2;
                g.fill(x - r, y - r, x + r + 1, y + r + 1, active ? 0xFFFFBF62 : 0xFF86A4A6);
                if (p.channel >= SpeakerBlockEntity.CH_LTF) g.fill(x - 1, y - 1, x + 2, y + 2, 0xFF172326);
            }
        }
        int x = (int) Math.round(ox), y = (int) Math.round(oy);
        g.fill(x - 3, y, x + 4, y + 2, 0xFF93DFAD);
        g.fill(x, y - 3, x + 2, y + 4, 0xFF93DFAD);
    }
}
