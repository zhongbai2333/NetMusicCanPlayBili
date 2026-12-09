package com.zhongbai233.net_music_can_play_bili.client.audio;

import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/** 用两侧限量洪泛识别被满碰撞方块包围的独立空间。 */
final class RoomAirConnectivity {
    /** 只在这次调用使用的世界和裁剪边界。边界外的方块保持未知。 */
    private final LevelReader world;
    /** 以方块坐标表示的裁剪体积，每轴都含首尾。 */
    private final int minX, maxX, minY, maxY, minZ, maxZ;
    /** 本轮遇到的满块和不可读取的格，避免重复查几何。 */
    private final LongOpenHashSet solid = new LongOpenHashSet(), unknown = new LongOpenHashSet();
    /** 搜索局部的区块缓存。 */
    private int chunkX = Integer.MIN_VALUE, chunkZ;
    private ChunkAccess chunk;
    /** 剩余允许读取方块的次数。 */
    private int remaining;
    /** 相遇的两条局部路径步数。未找到空气路径时为 -1。 */
    private int pathSteps = -1;

    /** 创建一次无跨场景状态的查询，不加载新区块。 */
    RoomAirConnectivity(LevelReader world, BlockPos min, BlockPos max, int readBudget) {
        this.world = world;
        minX = min.getX();
        maxX = max.getX();
        minY = min.getY();
        maxY = max.getY();
        minZ = min.getZ();
        maxZ = max.getZ();
        this.remaining = readBudget;
    }

    /** 满方块之间只有面邻接可用；所有薄碰撞体按可透气处理，使封闭判定偏保守。 */
    RoomAirRoute between(BlockPos source, BlockPos ear) {
        pathSteps = -1;
        if (source.equals(ear)) {
            pathSteps = 0;
            return RoomAirRoute.CONNECTED;
        }
        if (!open(source) || !open(ear)) return RoomAirRoute.UNKNOWN;
        var queues = new LongArrayFIFOQueue[]{new LongArrayFIFOQueue(), new LongArrayFIFOQueue()};
        var reached = new Long2IntOpenHashMap[]{new Long2IntOpenHashMap(), new Long2IntOpenHashMap()};
        long a = source.asLong(), b = ear.asLong();
        queues[0].enqueue(a);
        queues[1].enqueue(b);
        reached[0].put(a, 0);
        reached[1].put(b, 0);
        boolean[] boundary = {false, false};
        var cursor = new BlockPos.MutableBlockPos();
        Direction[] directions = Direction.values();
        while (remaining > 0 && (!queues[0].isEmpty() || !queues[1].isEmpty())) {
            int side = queues[1].isEmpty() || !queues[0].isEmpty() && queues[0].size() <= queues[1].size() ? 0 : 1;
            long packed = queues[side].dequeueLong();
            int nextStep = reached[side].get(packed) + 1;
            int x = BlockPos.getX(packed), y = BlockPos.getY(packed), z = BlockPos.getZ(packed);
            for (Direction direction : directions) {
                cursor.set(x + direction.getStepX(), y + direction.getStepY(), z + direction.getStepZ());
                long next = cursor.asLong();
                if (reached[side].containsKey(next) || solid.contains(next)) continue;
                if (reached[1 - side].containsKey(next)) {
                    pathSteps = nextStep + reached[1 - side].get(next);
                    return RoomAirRoute.CONNECTED;
                }
                if (open(cursor)) {
                    reached[side].put(next, nextStep);
                    queues[side].enqueue(next);
                } else if (unknown.contains(next)) {
                    boundary[side] = true;
                }
            }
            if (queues[side].isEmpty() && !boundary[side]) return RoomAirRoute.SEALED;
        }
        return RoomAirRoute.UNKNOWN;
    }

    private boolean open(BlockPos pos) {
        long key = pos.asLong();
        if (unknown.contains(key)) return false;
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        if (x < minX || x > maxX || y < minY || y > maxY || z < minZ || z > maxZ || remaining <= 0) {
            unknown.add(key);
            return false;
        }
        int cx = x >> 4, cz = z >> 4;
        if (cx != chunkX || cz != chunkZ) {
            chunk = world.getChunk(cx, cz, ChunkStatus.FULL, false);
            chunkX = cx;
            chunkZ = cz;
        }
        if (chunk == null) {
            unknown.add(key);
            return false;
        }
        remaining--;
        var state = chunk.getBlockState(pos);
        if (!state.isCollisionShapeFullBlock(world, pos)) return true;
        solid.add(key);
        return false;
    }

    int remainingReads() { return remaining; }

    int pathSteps() { return pathSteps; }
}
