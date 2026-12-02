package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.google.common.collect.Range;
import com.google.common.collect.RangeSet;
import com.google.common.collect.TreeRangeSet;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** 记录一次音箱采样的几何结果，三个采样点共用同一份临时区间表。 */
final class SpeakerRayCapture {
    private final RangeSet<Double> material = TreeRangeSet.create();
    private final List<SpeakerRaySegment> segments = new ArrayList<>();

    /** 记录音频计算实际使用的碰撞交段，合并相邻或重叠的材料。 */
    void hit(double enter, double exit) {
        material.add(Range.closedOpen(enter, exit));
    }

    /** 只在已遍历范围内补全空气段，远距离的两端分别完成，中间留空。 */
    void finish(Vec3 origin, Vec3 direction, double from, double to) {
        double cursor = Math.min(from, to), end = Math.max(from, to);
        for (Range<Double> hit : material.asRanges()) {
            double enter = Math.clamp(hit.lowerEndpoint(), cursor, end);
            double exit = Math.clamp(hit.upperEndpoint(), enter, end);
            append(origin, direction, cursor, enter, false);
            append(origin, direction, enter, exit, true);
            cursor = exit;
        }
        append(origin, direction, cursor, end, false);
        material.clear();
    }

    private void append(Vec3 origin, Vec3 direction, double from, double to, boolean insideMaterial) {
        if (to > from) {
            segments.add(new SpeakerRaySegment(origin.add(direction.scale(from)),
                    origin.add(direction.scale(to)), insideMaterial));
        }
    }

    /** 生成可供多帧显示和定格观察的一次完整采样。 */
    List<SpeakerRaySegment> segments() {
        return List.copyOf(segments);
    }
}
