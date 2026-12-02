package com.zhongbai233.net_music_can_play_bili.client.audio;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/** 在已加载的方块中测量声线穿过的材料厚度。材料损耗为游戏听感参数，单位为分贝。 */
public final class SpeakerSoundRay {
    private final LevelReader world;
    private final BlockPos speaker;
    private final Vec3 start;
    private final Vec3 direction;
    private final double length;
    private final @Nullable SpeakerRayCapture capture;
    private @Nullable Long2ObjectMap<BlockState> sliceStates;
    private boolean requireComplete;
    private boolean missingChunk;
    private double checkedEnd;
    private final BlockPos.MutableBlockPos below = new BlockPos.MutableBlockPos();
    private double lowLoss;
    private double extraHighLoss;
    private int chunkX = Integer.MIN_VALUE;
    private int chunkZ = Integer.MIN_VALUE;
    private ChunkAccess chunk;

    private SpeakerSoundRay(LevelReader world, BlockPos speaker, Vec3 from, Vec3 to, @Nullable SpeakerRayCapture capture) {
        this.world = world;
        this.speaker = speaker;
        this.capture = capture;
        start = from;
        Vec3 delta = to.subtract(from);
        length = delta.length();
        direction = length > 0 ? delta.scale(1 / length) : Vec3.ZERO;
    }

    /** 在喇叭口取三个固定采样点，按实际到达听者的各频段振幅合并部分遮挡。 */
    static SpeakerTransmission sample(LevelReader world, Vec3 listener, BlockPos speaker) {
        return sample(world, listener, speaker, null);
    }

    /** 可选地记录同一次遍历的路径，关闭调试时沿用普通声学计算。 */
    static SpeakerTransmission sample(LevelReader world, Vec3 listener, BlockPos speaker, @Nullable SpeakerRayCapture capture) {
        return sample(world, listener, speaker, capture, false);
    }

    /** 服务端参考座测量与播放共用材料和三条直达声线，经过未加载区块时放弃估计。 */
    public static @Nullable SpeakerTransmission measureSeat(LevelReader world, Vec3 listener, BlockPos speaker) {
        return sample(world, listener, speaker, null, true);
    }

    private static @Nullable SpeakerTransmission sample(LevelReader world, Vec3 listener, BlockPos speaker,
            @Nullable SpeakerRayCapture capture, boolean measureSeat) {
        Vec3 center = Vec3.atCenterOf(speaker);
        Vec3 delta = center.subtract(listener);
        if (delta.lengthSqr() < 0.25) return SpeakerTransmission.CLEAR;
        double horizontal = delta.horizontalDistance();
        Vec3 side = horizontal > 0.001 ? new Vec3(delta.z / horizontal, 0, -delta.x / horizontal)
                : new Vec3(1, 0, 0);
        double low = 0;
        double high = 0;
        for (int offset = -1; offset <= 1; offset++) {
            Vec3 ear = listener.add(side.scale(offset * 0.09));
            Vec3 cone = center.add(side.scale(offset * 0.27)).add(0, offset * 0.14, 0);
            SpeakerSoundRay ray = new SpeakerSoundRay(world, speaker, ear, cone, capture);
            if (measureSeat) {
                ray.requireComplete = true;
                ray.segment(0, ray.length);
                if (ray.missingChunk) return null;
            } else {
                ray.trace();
            }
            low += Math.pow(10, -Math.min(32, ray.lowLoss) / 20);
            high += Math.pow(10, -Math.min(60, ray.lowLoss + ray.extraHighLoss) / 20);
        }
        return low == 3 && high == 3 ? SpeakerTransmission.CLEAR
                : new SpeakerTransmission((float) (low / 3), (float) (high / low));
    }

    /**
     * 反射的每段传播需要完整覆盖，厚墙的损耗也继续累加。
     * @param sliceStates 方块坐标到状态的缓存，限于当前反射搜索切片
     */
    static @Nullable SpeakerTransmission between(LevelReader world, BlockPos speaker, Vec3 from, Vec3 to,
            Long2ObjectMap<BlockState> sliceStates) {
        SpeakerSoundRay ray = new SpeakerSoundRay(world, speaker, from, to, null);
        ray.sliceStates = sliceStates;
        ray.requireComplete = true;
        ray.segment(0, ray.length);
        if (ray.missingChunk) return null;
        return new SpeakerTransmission((float) Math.pow(10, -ray.lowLoss / 20),
                (float) Math.pow(10, -ray.extraHighLoss / 20));
    }

    /**
     * 同一主线程切片内多条反射常经过同一格。复用该格的方块状态，碰撞形状仍按实际位置求值。
     * @param states 以方块坐标为键、已读取的状态为值，传入空引用时直接读取区块
     */
    static BlockState stateAt(ChunkAccess chunk, BlockPos pos, @Nullable Long2ObjectMap<BlockState> states) {
        if (states == null) return chunk.getBlockState(pos);
        long key = pos.asLong();
        BlockState state = states.get(key);
        if (state == null) {
            state = chunk.getBlockState(pos);
            states.put(key, state);
        }
        return state;
    }

    /** 远距离广播仅采样两端各 48 格，避免沿最长数千格的广播范围遍历。 */
    private void trace() {
        if (length <= SpeakerDiffractionSearch.RANGE) {
            segment(0, length);
        } else {
            segment(0, 48);
            segment(length, length - 48);
        }
    }

    /** 使用原版体素遍历，遇到未加载区块或已达到最大衰减时结束这一段。 */
    private void segment(double from, double to) {
        double min = Math.min(from, to), max = Math.max(from, to);
        checkedEnd = to;
        BlockGetter.traverseBlocks(start.add(direction.scale(from)), start.add(direction.scale(to)), this,
                (ray, pos) -> {
                    int x = pos.getX() >> 4, z = pos.getZ() >> 4;
                    if (x != chunkX || z != chunkZ) {
                        chunk = world.getChunk(x, z, ChunkStatus.FULL, false);
                        chunkX = x;
                        chunkZ = z;
                    }
                    if (chunk == null) {
                        missingChunk = true;
                        if (capture != null) checkedEnd = cellBoundary(pos, from > to, min, max);
                        return Boolean.TRUE;
                    }
                    if (!pos.equals(speaker)) {
                        accumulate(stateAt(chunk, pos, sliceStates), pos, 0, min, max);
                    }
                    // 栅栏、围墙和关闭的栅栏门会伸入上方半格。
                    below.set(pos.getX(), pos.getY() - 1, pos.getZ());
                    BlockState lower = stateAt(chunk, below, sliceStates);
                    if (lower.hasLargeCollisionShape() && !below.equals(speaker)) {
                        accumulate(lower, below, 1, min, max);
                    }
                    if (!requireComplete && lowLoss >= 32 && lowLoss + extraHighLoss >= 60) {
                        if (capture != null) checkedEnd = cellBoundary(pos, to > from, min, max);
                        return Boolean.TRUE;
                    }
                    return null;
                }, ray -> Boolean.FALSE);
        if (capture != null) capture.finish(start, direction, from, checkedEnd);
    }

    /** 未加载区块截在入面，达到衰减上限截在最后已检查格的出面，同时支持反向遍历。 */
    private double cellBoundary(BlockPos pos, boolean farFace, double min, double max) {
        double x = start.x - pos.getX(), y = start.y - pos.getY(), z = start.z - pos.getZ();
        double distance = farFace
                ? Math.min(far(x, direction.x, 0, 1), Math.min(far(y, direction.y, 0, 1), far(z, direction.z, 0, 1)))
                : Math.max(near(x, direction.x, 0, 1), Math.max(near(y, direction.y, 0, 1), near(z, direction.z, 0, 1)));
        return Math.clamp(distance, min, max);
    }

    /** 把同一方块内不重叠的形状片段合并后计算一次表面和厚度损耗。 */
    private void accumulate(BlockState state, BlockPos pos, int yCell, double from, double to) {
        if (state.isAir()) return;
        VoxelShape shape = state.getCollisionShape(world, pos);
        if (shape.isEmpty()) return;
        double thickness = 0;
        if (shape == Shapes.block()) {
            if (yCell == 0) thickness = distanceInside(pos, 0, 0, 0, 1, 1, 1, from, to);
        } else {
            for (AABB box : shape.toAabbs()) {
                double bottom = Math.max(yCell, box.minY), top = Math.min(yCell + 1, box.maxY);
                if (top > bottom) {
                    thickness += distanceInside(pos, box.minX, bottom, box.minZ,
                            box.maxX, top, box.maxZ, from, to);
                }
            }
        }
        if (thickness <= 0) return;
        // 薄门、玻璃片也有表面损耗，擦过边缘时连续趋近于零。
        double depth = thickness + Math.min(0.35, thickness * 3);
        SpeakerSurfaceMaterial material = SpeakerSurfaceMaterial.of(world, pos, state);
        lowLoss += material.lowLoss * depth;
        extraHighLoss += material.extraHighLoss * depth;
    }

    /** 求有界射线和轴对齐盒的交段长度，平行于共享面的射线只归入一侧。 */
    private double distanceInside(BlockPos pos, double x0, double y0, double z0,
            double x1, double y1, double z1, double from, double to) {
        double x = start.x - pos.getX(), y = start.y - pos.getY(), z = start.z - pos.getZ();
        double enter = Math.max(from, Math.max(near(x, direction.x, x0, x1),
                Math.max(near(y, direction.y, y0, y1), near(z, direction.z, z0, z1))));
        double exit = Math.min(to, Math.min(far(x, direction.x, x0, x1),
                Math.min(far(y, direction.y, y0, y1), far(z, direction.z, z0, z1))));
        if (capture != null && exit > enter) capture.hit(enter, exit);
        return Math.max(0, exit - enter);
    }

    private static double near(double origin, double delta, double min, double max) {
        if (delta == 0) return origin >= min && origin < max ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        return ((delta > 0 ? min : max) - origin) / delta;
    }

    private static double far(double origin, double delta, double min, double max) {
        return delta == 0 ? Double.POSITIVE_INFINITY : ((delta > 0 ? max : min) - origin) / delta;
    }
}
