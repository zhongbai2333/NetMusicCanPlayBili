package com.zhongbai233.net_music_can_play_bili.client.audio;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** 以镜像声源法寻找碰撞形状六个方向的外表面。游标可以跨 tick，区块查询仅访问已加载区块。 */
final class SpeakerReflectionSearch {
    private static final double EPS = 0.00001;
    private static final Comparator<SpeakerReflection> STRONGEST =
            Comparator.comparingDouble(SpeakerReflection::lowGain).reversed();
    private final LevelReader world;
    private final BlockPos speaker;
    private final Vec3 source;
    final Vec3 listener;
    private final double direct;
    private final boolean includeCorners;
    private final Map<Direction, ArrayDeque<BlockPos>> cells = new EnumMap<>(Direction.class);
    private final Map<Direction, Map<Double, SpeakerReflection>> planes = new EnumMap<>(Direction.class);
    private final List<SpeakerReflection> best = new ArrayList<>(SpeakerReflection.MAX_PER_SPEAKER);
    private @Nullable ArrayDeque<SpeakerReflection> candidates;
    private @Nullable List<SpeakerReflection> knownPaths;
    private @Nullable List<SpeakerReflection> cornerWalls;
    private final List<SpeakerReflection> corners = new ArrayList<>();
    private int nextPair;
    private @Nullable SpeakerReflectionProbe probe;
    private int lastChunkX = Integer.MIN_VALUE, lastChunkZ = Integer.MIN_VALUE;
    private @Nullable ChunkAccess chunk;
    private final Long2ObjectOpenHashMap<BlockState> sliceStates = new Long2ObjectOpenHashMap<>();

    SpeakerReflectionSearch(LevelReader world, BlockPos speaker, Vec3 listener, boolean includeCorners) {
        this(world, speaker, listener, includeCorners, null);
    }

    /** 有上次全搜的路径时只重算这些平面上的交点。这些候选仍要逐段检查透射。 */
    SpeakerReflectionSearch(LevelReader world, BlockPos speaker, Vec3 listener, boolean includeCorners,
            @Nullable List<SpeakerReflection> knownPaths) {
        this.world = world;
        this.speaker = speaker;
        this.source = Vec3.atCenterOf(speaker);
        this.listener = listener;
        this.includeCorners = includeCorners;
        direct = source.distanceTo(listener);
        if (direct >= SpeakerReflection.MAX_DISTANCE) return;
        if (knownPaths == null) {
            for (Direction normal : Direction.values()) collectCells(normal);
        } else {
            this.knownPaths = knownPaths;
        }
    }

    /** 只沿原来的有序平面重建镜像，接触点、材质及传播距离取自当前耳位。 */
    private @Nullable SpeakerReflection reproject(SpeakerReflection path) {
        Direction normal = path.normal();
        Direction.Axis axis = normal.getAxis();
        double plane = path.point().get(axis);
        if (!facesBothEndpoints(normal, plane)) return null;
        var first = path.firstBounce();
        if (first != null) {
            if (!includeCorners) return null;
            double firstPlane = first.point().get(first.normal().getAxis());
            return facesBothEndpoints(first.normal(), firstPlane)
                    ? corner(first.normal(), firstPlane, normal, plane) : null;
        }
        var hit = contactAt(point(axis, plane), normal);
        return hit == null ? null : SpeakerReflection.fromContacts(source, listener, direct, null, hit);
    }

    private boolean facesBothEndpoints(Direction normal, double plane) {
        Direction.Axis axis = normal.getAxis();
        return normal.getAxisDirection() == Direction.AxisDirection.POSITIVE
                ? Math.min(source.get(axis), listener.get(axis)) - plane >= EPS
                : plane - Math.max(source.get(axis), listener.get(axis)) >= EPS;
    }

    /** 每个候选面所在格只在镜像交点覆盖的窄带里查找，包括可能从下一格伸出的形状。 */
    private void collectCells(Direction normal) {
        Direction.Axis axis = normal.getAxis();
        double s = source.get(axis), l = listener.get(axis);
        double normalSpan = Math.sqrt(SpeakerReflection.MAX_DISTANCE * SpeakerReflection.MAX_DISTANCE
                - direct * direct + (s - l) * (s - l));
        boolean positive = normal.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        double min = positive ? (s + l - normalSpan) / 2 : Math.max(s, l) + EPS;
        double max = positive ? Math.min(s, l) - EPS : (s + l + normalSpan) / 2;
        var found = new LinkedHashSet<BlockPos>();
        for (int layer = (int) Math.floor(min) - 1; layer <= (int) Math.floor(max); layer++) {
            double low = Math.max(layer, min), high = Math.min(layer + 1, max);
            if (low > high) continue;
            Vec3 a = point(axis, low).with(axis, layer + .5);
            Vec3 b = point(axis, high).with(axis, layer + .5);
            addCell(found, BlockPos.containing(a));
            BlockGetter.traverseBlocks(a, b, found, (set, pos) -> {
                addCell(set, pos);
                return null;
            }, set -> false);
            addCell(found, BlockPos.containing(b));
        }
        cells.put(normal, new ArrayDeque<>(found));
        planes.put(normal, new HashMap<>());
    }

    private static void addCell(LinkedHashSet<BlockPos> found, BlockPos pos) {
        found.add(pos.immutable());
        found.add(pos.below());
    }

    private Vec3 point(Direction.Axis axis, double plane) {
        double l = listener.get(axis);
        double t = (plane - l) / (2 * plane - source.get(axis) - l);
        return listener.lerp(source, t).with(axis, plane);
    }

    /** 按候选格或墙面对分摊寻面开销。一次反射的两段和二次反射的三段都计入声线预算。 */
    boolean advance(int cellBudget, int rayBudget) {
        // 缓存只在当前切片内有效，跨 tick 后区块可能已卸载。
        lastChunkX = Integer.MIN_VALUE;
        sliceStates.clear();
        boolean projectedNow = knownPaths != null;
        if (projectedNow) {
            candidates = new ArrayDeque<>(knownPaths.size());
            for (var path : knownPaths) {
                var updated = reproject(path);
                if (updated != null) candidates.add(updated);
            }
            knownPaths = null;
        }
        if (candidates == null) {
            for (var entry : cells.entrySet()) {
                var queue = entry.getValue();
                while (!queue.isEmpty()) {
                    if (cellBudget-- <= 0) return false;
                    inspect(entry.getKey(), queue.removeFirst());
                }
            }
            if (includeCorners) {
                if (cornerWalls == null) {
                    cornerWalls = planes.entrySet().stream().filter(entry -> entry.getKey().getAxis().isHorizontal())
                            .flatMap(entry -> entry.getValue().values().stream().min(STRONGEST).stream()).toList();
                }
                int count = cornerWalls.size();
                while (nextPair < count * count) {
                    var a = cornerWalls.get(nextPair / count);
                    var b = cornerWalls.get(nextPair % count);
                    if (a.normal().getAxis() != b.normal().getAxis()) {
                        if (cellBudget-- <= 0) return false;
                        var corner = corner(a.normal(), a.point().get(a.normal().getAxis()),
                                b.normal(), b.point().get(b.normal().getAxis()));
                        if (corner != null) corners.add(corner);
                    }
                    nextPair++;
                }
            }
            var all = new ArrayList<>(corners);
            planes.values().forEach(map -> all.addAll(map.values()));
            all.sort(STRONGEST);
            candidates = new ArrayDeque<>(all);
        }
        while (probe != null || !candidates.isEmpty()) {
            if (probe == null) {
                SpeakerReflection path = candidates.removeFirst();
                var weakest = weakestInGroup(path);
                if (weakest != null && path.lowGain() <= weakest.lowGain()) continue;
                probe = new SpeakerReflectionProbe(path, EPS);
            }
            if (rayBudget-- <= 0) return false;
            if (!probe.advance(world, speaker, sliceStates)) continue;
            var audible = probe.result();
            probe = null;
            if (audible == null) continue;
            var weakest = weakestInGroup(audible);
            if (weakest != null && audible.lowGain() <= weakest.lowGain()) continue;
            if (weakest != null) best.remove(weakest);
            best.add(audible);
            best.sort(STRONGEST);
        }
        // 分段验证期间玩家可能拆墙或卸载其区块，发布前复核最终选中的接触点。
        if (!projectedNow) {
            best.removeIf(path -> !contactMatches(path.point(), path.normal(), path.materialKey())
                    || path.firstBounce() != null && !contactMatches(path.firstBounce().point(),
                            path.firstBounce().normal(), path.firstBounce().materialKey()));
        }
        return true;
    }

    List<SpeakerReflection> result() {
        return List.copyOf(best);
    }

    /** 同类路径之间比较透射后的振幅，墙角二次反射单独保留最强的一条。 */
    private @Nullable SpeakerReflection weakestInGroup(SpeakerReflection candidate) {
        if (candidate.firstBounce() != null) {
            for (var path : best) if (path.firstBounce() != null) return path;
            return null;
        }
        Direction normal = candidate.normal();
        boolean side = normal.getAxis().isHorizontal();
        int capacity = side ? SpeakerReflection.MAX_SIDE_PATHS : 1;
        for (var path : best) {
            if (path.firstBounce() != null) continue;
            boolean sameGroup = side ? path.normal().getAxis().isHorizontal() : path.normal() == normal;
            if (sameGroup && --capacity == 0) return path;
        }
        return null;
    }

    private void inspect(Direction normal, BlockPos pos) {
        if (pos.equals(speaker)) return;
        BlockState state = stateAt(pos);
        if (state == null || state.isAir()) return;
        Direction.Axis axis = normal.getAxis();
        boolean positive = normal.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        var known = planes.get(normal);
        for (AABB local : state.getCollisionShape(world, pos).toAabbs()) {
            AABB box = local.move(pos);
            double plane = positive ? box.max(axis) : box.min(axis);
            if (known.containsKey(plane) || !facesBothEndpoints(normal, plane)) continue;
            Vec3 p = point(axis, plane);
            if (!containsOnFace(box, p, axis)) continue;
            if (!exposed(p.relative(normal, EPS))) continue;
            var path = SpeakerReflection.fromContacts(source, listener, direct, null,
                    SpeakerReflectionContact.at(world, pos, state, p, normal));
            if (path != null) known.put(plane, path);
        }
    }

    /** 依次镜像两次，再从耳位逆向解出两个反射点。共边上的重合命中只算一次接触。 */
    private @Nullable SpeakerReflection corner(Direction normalA, double planeA, Direction normalB, double planeB) {
        Direction.Axis axisA = normalA.getAxis(), axisB = normalB.getAxis();
        Vec3 imageA = source.with(axisA, 2 * planeA - source.get(axisA));
        Vec3 imageAB = imageA.with(axisB, 2 * planeB - imageA.get(axisB));
        if (listener.distanceToSqr(imageAB) > SpeakerReflection.MAX_DISTANCE * SpeakerReflection.MAX_DISTANCE) return null;
        Vec3 p2 = intersection(listener, imageAB, axisB, planeB);
        if (p2 == null) return null;
        Vec3 p1 = intersection(p2, imageA, axisA, planeA);
        if (p1 == null || p1.distanceToSqr(p2) <= EPS * EPS) return null;
        var first = contactAt(p1, normalA);
        if (first == null) return null;
        var last = contactAt(p2, normalB);
        return last == null ? null : SpeakerReflection.fromContacts(source, listener, direct, first, last);
    }

    private static @Nullable Vec3 intersection(Vec3 from, Vec3 to, Direction.Axis axis, double plane) {
        double delta = to.get(axis) - from.get(axis);
        if (Math.abs(delta) <= EPS) return null;
        double t = (plane - from.get(axis)) / delta;
        return t > 0 && t < 1 ? from.lerp(to, t).with(axis, plane) : null;
    }

    private boolean contactMatches(Vec3 p, Direction normal, String materialKey) {
        var contact = contactAt(p, normal);
        return contact != null && contact.materialKey().equals(materialKey);
    }

    /** 两次反射的命中方块可以和一次反射不同，按各点实际的薄面、孔洞和材质重新取样。 */
    private @Nullable SpeakerReflectionContact contactAt(Vec3 p, Direction normal) {
        if (!exposed(p.relative(normal, EPS))) return null;
        BlockPos cell = BlockPos.containing(p.relative(normal, -EPS));
        var contact = contactIn(cell, p, normal);
        return contact != null ? contact : contactIn(cell.below(), p, normal);
    }

    private @Nullable SpeakerReflectionContact contactIn(BlockPos pos, Vec3 p, Direction normal) {
        if (pos.equals(speaker)) return null;
        BlockState state = stateAt(pos);
        if (state == null || state.isAir()) return null;
        Direction.Axis axis = normal.getAxis();
        boolean positive = normal.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        for (var local : state.getCollisionShape(world, pos).toAabbs()) {
            AABB box = local.move(pos);
            if ((positive ? box.max(axis) : box.min(axis)) == p.get(axis)
                    && containsOnFace(box, p, axis)) {
                return SpeakerReflectionContact.at(world, pos, state, p, normal);
            }
        }
        return null;
    }

    /** 法线坐标移入盒内，仅在两个切向轴上按原版半开区间判定归属。 */
    private static boolean containsOnFace(AABB box, Vec3 p, Direction.Axis axis) {
        return box.contains(p.with(axis, (box.min(axis) + box.max(axis)) * .5));
    }

    /** 反射点外侧必须是空气或形状的空隙，排除盒子内部拼接面和相邻墙砖的接缝。 */
    private boolean exposed(Vec3 outside) {
        BlockPos pos = BlockPos.containing(outside);
        BlockState state = stateAt(pos);
        if (state == null || contains(state, pos, outside)) return false;
        BlockPos lower = pos.below();
        BlockState below = stateAt(lower);
        return below != null && (!below.hasLargeCollisionShape() || !contains(below, lower, outside));
    }

    private boolean contains(BlockState state, BlockPos pos, Vec3 point) {
        if (state.isAir()) return false;
        Vec3 local = point.subtract(pos.getX(), pos.getY(), pos.getZ());
        return state.getCollisionShape(world, pos).toAabbs().stream().anyMatch(box -> box.contains(local));
    }

    private @Nullable BlockState stateAt(BlockPos pos) {
        int x = pos.getX() >> 4, z = pos.getZ() >> 4;
        if (x != lastChunkX || z != lastChunkZ) {
            chunk = world.getChunk(x, z, ChunkStatus.FULL, false);
            lastChunkX = x;
            lastChunkZ = z;
        }
        return chunk == null ? null : SpeakerSoundRay.stateAt(chunk, pos, sliceStates);
    }
}
