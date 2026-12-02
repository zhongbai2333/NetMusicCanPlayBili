package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;

/** 在上方及两个侧向截面中拉紧绕过障碍的折线。只发布从声源到耳位逐段核实畅通的路径。 */
final class SpeakerDiffractionSearch {
    static final int RANGE = 256;
    private final BlockPos speaker;
    private final Vec3 source;
    final Vec3 listener;
    private final Direction[] directions;
    private final NavigableMap<Double, Double> supports = new TreeMap<>();
    private List<Vec3> route;
    private int direction, leg, revisions;
    private int verificationLeg = -1;
    private @Nullable SpeakerDiffraction best;

    SpeakerDiffractionSearch(BlockPos speaker, Vec3 listener) {
        this.speaker = speaker;
        this.source = Vec3.atCenterOf(speaker);
        this.listener = listener;
        Direction side = Math.abs(listener.x - source.x) > Math.abs(listener.z - source.z)
                ? Direction.SOUTH : Direction.EAST;
        directions = new Direction[]{Direction.UP, side, side.getOpposite()};
        resetSection();
    }

    /** 一步只验证一条可见性射线，用尽预算后从同一个轮廓继续。 */
    boolean advance(LevelReader level, int budget) {
        var geometry = new AcousticGeometry(level);
        while (budget-- > 0) {
            if (direction == directions.length) {
                if (best == null) return true;
                // 搜索可能跨过多个游戏刻。发布前复查中央遮挡和获选路径上的每一段。
                if (verificationLeg < 0) {
                    var blocker = geometry.cast(source, listener, speaker);
                    if (blocker == null || blocker.material() == null) {
                        best = null;
                        return true;
                    }
                } else {
                    var points = best.points();
                    if (geometry.cast(points.get(verificationLeg), points.get(verificationLeg + 1), speaker) != null) {
                        best = null;
                        return true;
                    }
                    if (verificationLeg + 2 == points.size()) return true;
                }
                verificationLeg++;
                continue;
            }
            Direction outward = directions[direction];
            var hit = geometry.cast(route.get(leg), route.get(leg + 1), speaker);
            if (hit == null) {
                if (++leg < route.size() - 1) continue;
                if (route.size() > 2) {
                    var path = SpeakerDiffraction.from(route);
                    if (path.delaySeconds() * SpeakerReflection.SOUND_SPEED <= 32
                            && (best == null || path.lowGain() > best.lowGain())) best = path;
                } else {
                    // 中央路径已经重开，旧遮挡无需再求绕射。
                    best = null;
                    return true;
                }
            } else if (hit.material() != null && revisions++ < 24
                    && addSupport(geometry.extendSolid(hit, outward, speaker), outward)) {
                route = hull(outward);
                double excess = 0;
                for (int i = 1; i < route.size(); i++) excess += route.get(i - 1).distanceTo(route.get(i));
                excess -= source.distanceTo(listener);
                // 加入更多障碍只会增加路程。已经劣于最佳路径的截面不用继续探测。
                if (excess <= 32 && (best == null || excess < best.delaySeconds() * SpeakerReflection.SOUND_SPEED)) {
                    leg = 0;
                    continue;
                }
            }
            direction++;
            if (direction < directions.length) resetSection();
        }
        return direction == directions.length && best == null;
    }

    @Nullable SpeakerDiffraction result() {
        return best;
    }

    private void resetSection() {
        supports.clear();
        var outward = directions[direction];
        double sign = outward.getAxisDirection().getStep();
        supports.put(0d, sign * source.get(outward.getAxis()));
        supports.put(1d, sign * listener.get(outward.getAxis()));
        route = List.of(source, listener);
        leg = revisions = 0;
    }

    /** 把碰撞盒在搜索截面内的两条外缘加入轮廓，源点和耳位固定。 */
    private boolean addSupport(AABB obstacle, Direction outward) {
        var box = obstacle.inflate(.004);
        var axis = outward.getAxis();
        double lo = 0, hi = 1;
        for (var tangent : Direction.Axis.values()) {
            if (tangent == axis) continue;
            double a = source.get(tangent), step = listener.get(tangent) - a;
            if (Math.abs(step) < 1e-9) {
                if (a < box.min(tangent) || a > box.max(tangent)) return false;
                continue;
            }
            double enter = (box.min(tangent) - a) / step, exit = (box.max(tangent) - a) / step;
            lo = Math.max(lo, Math.min(enter, exit));
            hi = Math.min(hi, Math.max(enter, exit));
        }
        if (hi <= lo) return false;
        double height = outward.getAxisDirection() == Direction.AxisDirection.POSITIVE ? box.max(axis) : -box.min(axis);
        if ((lo == 0 && height > supports.get(0d)) || (hi == 1 && height > supports.get(1d))) return false;
        boolean changed = false;
        for (double t : new double[]{lo, hi}) {
            if (t > 0 && t < 1 && supports.getOrDefault(t, Double.NEGATIVE_INFINITY) < height) {
                supports.put(t, height);
                changed = true;
            }
        }
        return changed;
    }

    private List<Vec3> hull(Direction outward) {
        var knots = new ArrayList<Double>();
        supports.forEach((t, y) -> {
            while (knots.size() >= 2) {
                double b = knots.getLast(), a = knots.get(knots.size() - 2);
                if ((supports.get(b) - supports.get(a)) * (t - b) > (y - supports.get(b)) * (b - a)) break;
                knots.removeLast();
            }
            knots.add(t);
        });
        int sign = outward.getAxisDirection().getStep();
        return knots.stream().map(t -> source.lerp(listener, t).with(outward.getAxis(), supports.get(t) * sign)).toList();
    }
}
