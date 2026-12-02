package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import org.jspecify.annotations.Nullable;

/** 在已加载的碰撞形状上取第一个表面，供绕射的可见性验证和听者的房间采样共用。 */
final class AcousticGeometry {
    private final LevelReader world;
    private int cx = Integer.MIN_VALUE, cz;
    private @Nullable ChunkAccess chunk;

    AcousticGeometry(LevelReader world) {
        this.world = world;
    }

    /** 空结果表示全段是空气。未知区块返回无材质的命中，调用方不能把它当作开口。 */
    @Nullable Hit cast(Vec3 from, Vec3 to, @Nullable BlockPos ignore) {
        return BlockGetter.traverseBlocks(from, to, this, (geometry, cell) -> {
            BlockState state = state(cell);
            if (state == null) return new Hit(from, Direction.UP, new AABB(cell), null);
            Hit own = cell.equals(ignore) ? null : clip(state, cell, from, to);
            BlockPos lower = cell.below();
            BlockState below = state(lower);
            Hit overhang = below == null || lower.equals(ignore) || !below.hasLargeCollisionShape()
                    ? null : clip(below, lower, from, to);
            return overhang != null && (own == null || from.distanceToSqr(overhang.point) < from.distanceToSqr(own.point))
                    ? overhang : own;
        }, geometry -> null);
    }

    private @Nullable BlockState state(BlockPos cell) {
        int x = cell.getX() >> 4, z = cell.getZ() >> 4;
        if (x != cx || z != cz) {
            cx = x;
            cz = z;
            chunk = world.getChunk(x, z, ChunkStatus.FULL, false);
        }
        return chunk == null ? null : chunk.getBlockState(cell);
    }

    private @Nullable Hit clip(BlockState state, BlockPos pos, Vec3 from, Vec3 to) {
        if (state.isAir()) return null;
        var shape = state.getCollisionShape(world, pos);
        if (shape.isEmpty()) return null;
        var contact = shape.clip(from, to, pos);
        if (contact == null) return null;
        var point = contact.getLocation();
        var normal = contact.getDirection();
        AABB box = new AABB(pos);
        if (shape != Shapes.block()) {
            Vec3 inside = point.relative(normal, -.000001);
            for (var part : shape.toAabbs()) {
                var bounds = part.move(pos);
                if (bounds.inflate(.000002).contains(inside)) {
                    box = bounds;
                    break;
                }
            }
        }
        return new Hit(point, normal, box, SpeakerSurfaceMaterial.of(world, pos, state));
    }

    /** 连续满方块柱只需一次抬升。非满块的接触边保持其精确包围盒。 */
    AABB extendSolid(Hit hit, Direction outward, BlockPos speaker) {
        AABB box = hit.box;
        BlockPos cell = BlockPos.containing(box.getCenter());
        if (!box.equals(new AABB(cell))) return box;
        for (int i = 0; i < 32; i++) {
            cell = cell.relative(outward);
            BlockState state = state(cell);
            if (cell.equals(speaker) || state == null || state.isAir()
                    || state.getCollisionShape(world, cell) != Shapes.block()) break;
            box = box.minmax(new AABB(cell));
        }
        return box;
    }

    /** 反射表面，或射线遇到未知几何时的边界。 */
    record Hit(Vec3 point, Direction normal, AABB box, @Nullable SpeakerSurfaceMaterial material) {}
}
