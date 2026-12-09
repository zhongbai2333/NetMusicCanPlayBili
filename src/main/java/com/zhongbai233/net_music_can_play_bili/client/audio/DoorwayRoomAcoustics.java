package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import java.util.HashMap;
import java.util.Map;

/** 听者与相邻发声空间通过一处开口耦合。先选路径，再为整组音箱复核一次开口。 */
final class DoorwayRoomAcoustics {
    private final ListenerRoomAcoustics hall = new ListenerRoomAcoustics();
    private LevelReader world;
    private SpeakerDiffraction candidate, active;
    private record Membership(boolean connected, long checked) {}
    private final Map<Vec3, Membership> members = new HashMap<>();
    private AcousticGeometry geometry;
    private int memberChecks;
    private Vec3 opening, inside, direction = Vec3.ZERO, rejected;
    private long rejectUntil, previousTick;
    private float best;
    private SpeakerRoomResponse response = SpeakerRoomResponse.OPEN;

    void begin(LevelReader level) {
        if (world != level) {
            clear();
            world = level;
        }
        candidate = null;
        best = 0;
    }

    void offer(SpeakerDiffraction path, float audibility, Vec3 ear, long now) {
        if (path == null || path.points().size() < 3 || path.points().size() > 8) return;
        if (path.points().getFirst().distanceToSqr(ear) > 32 * 32 || path.points().getLast().distanceToSqr(ear) > 4) return;
        if (now < rejectUntil && rejected != null && rejected.distanceToSqr(path.point()) < .25) return;
        float score = path.lowGain() * audibility;
        if (opening != null && path.point().distanceToSqr(opening) < 2.25) score *= 1.2f;
        if (score > best) {
            best = score;
            candidate = path;
        }
    }

    SpeakerRoomResponse tick(Vec3 ear, long now) {
        float blend = previousTick == 0 ? 1 : (float) -Math.expm1(-Math.max(0, now - previousTick) / 150_000_000.0);
        previousTick = now;
        active = null;
        memberChecks = 0;
        members.values().removeIf(m -> now - m.checked > 2_000_000_000L);
        SpeakerRoomResponse target = SpeakerRoomResponse.OPEN;
        if (candidate != null) {
            geometry = new AcousticGeometry(world);
            Vec3 probe = roomProbe(geometry, candidate, ear);
            if (probe != null) {
                if (inside == null || probe.distanceToSqr(inside) > 16
                        || geometry.cast(inside, probe, null) != null) {
                    hall.clear();
                    members.clear();
                    inside = probe;
                }
                if (opening != null && candidate.point().distanceToSqr(opening) > 2.25) members.clear();
                active = candidate;
                opening = candidate.point();
                direction = direction.lerp(opening.subtract(ear).normalize(), blend);
                var sampled = hall.tick(world, inside, now, 6);
                target = new SpeakerRoomResponse(sampled.lowSeconds(), sampled.midSeconds(), sampled.highSeconds(),
                        (float) Math.min(.1, sampled.predelay() + candidate.delaySeconds()), sampled.gain());
            } else {
                rejected = candidate.point();
                rejectUntil = now + 200_000_000L;
            }
        }
        // 关门时保持原衰减时间，单独淡出效果发送与尾音。
        if (target.gain() == 0) target = new SpeakerRoomResponse(response.lowSeconds(), response.midSeconds(),
                response.highSeconds(), response.predelay(), 0);
        response = response.toward(target, blend);
        if (target.gain() == 0 && response.gain() < .001f) {
            response = SpeakerRoomResponse.OPEN;
            if (active == null) direction = Vec3.ZERO;
        }
        return response;
    }

    private static Vec3 roomProbe(AcousticGeometry geometry, SpeakerDiffraction path, Vec3 ear) {
        var points = path.points();
        Vec3 source = points.getFirst();
        var speaker = BlockPos.containing(source);
        var wall = geometry.cast(source, ear, speaker);
        if (wall == null || wall.material() == null || wall.normal().getAxis() == Direction.Axis.Y) return null;
        for (int i = 1; i < points.size(); i++) {
            var end = i == points.size() - 1 ? ear : points.get(i);
            if (geometry.cast(points.get(i - 1), end, speaker) != null) return null;
        }
        var edge = points.get(1);
        Vec3 probe = edge.lerp(source, Math.min(.65, 3 / Math.max(.01, edge.distanceTo(source))));
        // 山脊和露天屏障也能绕射。只把有顶的源侧空间作为相邻房间。
        var roof = geometry.cast(probe, probe.add(0, 24, 0), speaker);
        if (roof == null || roof.material() == null) return null;
        // 矮家具上方通透，独立窄柱侧方通透。复查源侧屋顶下方以及背离开口的一小段隔墙。
        var face = wall.normal();
        var top = wall.point().with(Direction.Axis.Y, Math.max(wall.point().y, roof.point().y - .3));
        if (!crossesWall(geometry, top, face)) return null;
        var tangent = face.getAxis() == Direction.Axis.X ? Direction.Axis.Z : Direction.Axis.X;
        double side = Math.signum(wall.point().get(tangent) - edge.get(tangent));
        var along = wall.point().with(tangent, wall.point().get(tangent) + (side == 0 ? 1 : side) * 1.25);
        return crossesWall(geometry, along, face) ? probe : null;
    }

    private static boolean crossesWall(AcousticGeometry geometry, Vec3 p, Direction normal) {
        var hit = geometry.cast(p.relative(normal, .25), p.relative(normal, -.25), null);
        return hit != null && hit.material() != null;
    }

    float sendFor(SpeakerDiffraction path) {
        if (path == null || active == null || path.points().size() < 3
                || path.point().distanceToSqr(opening) > 2.25
                || path.points().get(1).distanceToSqr(active.points().get(1)) > 4) return 0;
        var inward = active.points().getFirst().subtract(opening);
        if (path.points().getFirst().subtract(opening).dot(inward) <= 0) return 0;
        if (active == path) return path.lowGain();
        var source = path.points().getFirst();
        var member = members.get(source);
        if ((member == null || previousTick - member.checked > 1_000_000_000L) && memberChecks < 2) {
            memberChecks++;
            boolean connected = geometry.cast(source, inside, BlockPos.containing(source)) == null;
            member = new Membership(connected, previousTick);
            members.put(source, member);
        }
        return member != null && member.connected ? path.lowGain() : 0;
    }

    Vec3 direction() { return direction; }

    /** 这里只返回本刻已经过几何复核的开口。 */
    @Nullable SpeakerDiffraction validatedOpening() { return active; }

    void invalidate(LevelReader level, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        if (world != level || inside == null) return;
        if (inside.x + 56 < minX || inside.x - 56 > maxX || inside.y + 56 < minY || inside.y - 56 > maxY
                || inside.z + 56 < minZ || inside.z - 56 > maxZ) return;
        hall.resampleSoon();
        members.keySet().removeIf(source -> Math.min(source.x, inside.x) <= maxX + 1 && Math.max(source.x, inside.x) >= minX
                && Math.min(source.y, inside.y) <= maxY + 1 && Math.max(source.y, inside.y) >= minY
                && Math.min(source.z, inside.z) <= maxZ + 1 && Math.max(source.z, inside.z) >= minZ);
        rejected = null;
    }

    void clear() {
        hall.clear();
        world = null;
        geometry = null;
        members.clear();
        candidate = active = null;
        inside = opening = rejected = null;
        direction = Vec3.ZERO;
        response = SpeakerRoomResponse.OPEN;
        previousTick = rejectUntil = 0;
    }
}
