package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** 从当前游戏 JAR 读取原版结构块模板，直接保留每个方块的材质与状态。 */
final class RoomVanillaLayout {
    /** 结构模板本身的无界面方块世界。 */
    final AcousticMlScene scene = new AcousticMlScene();
    /** 从结构内部有地板的空气位置取到的声源与耳位。 */
    final List<BlockPos> positions;

    /** 读取模板首套调色板，实体、方块实体和所在世界的拼装不参与实验。 */
    RoomVanillaLayout(String structure, long seed) throws IOException {
        int xSize, ySize, zSize;
        try (var stream = RoomVanillaLayout.class.getResourceAsStream("/data/minecraft/structure/" + structure + ".nbt")) {
            if (stream == null) throw new IOException("找不到原版结构 " + structure);
            var root = NbtIo.readCompressed(stream, NbtAccounter.create(32 * 1024 * 1024));
            var size = root.getListOrEmpty("size");
            xSize = size.getIntOr(0, 0);
            ySize = size.getIntOr(1, 0);
            zSize = size.getIntOr(2, 0);
            if (Math.min(xSize, Math.min(ySize, zSize)) < 2 || ySize > 62) {
                throw new IOException("结构大小不适于声学采样 " + structure);
            }
            var palette = root.getListOrEmpty("palette");
            var variants = root.getListOrEmpty("palettes");
            if (palette.isEmpty() && !variants.isEmpty() && variants.getFirst() instanceof ListTag variant) {
                palette = variant;
            }
            if (palette.isEmpty()) throw new IOException("结构缺少方块调色板 " + structure);
            var states = new BlockState[palette.size()];
            for (int i = 0; i < states.length; i++) {
                states[i] = NbtUtils.readBlockState(BuiltInRegistries.BLOCK, palette.getCompoundOrEmpty(i));
            }
            var blocks = root.getListOrEmpty("blocks");
            for (int i = 0; i < blocks.size(); i++) {
                var block = blocks.getCompoundOrEmpty(i);
                BlockState state = states[block.getIntOr("state", 0)];
                if (state.isAir() || state.is(Blocks.STRUCTURE_VOID) || state.is(Blocks.STRUCTURE_BLOCK)
                        || state.is(Blocks.JIGSAW)) continue;
                var pos = block.getListOrEmpty("pos");
                scene.put(pos.getIntOr(0, 0) - xSize / 2, 64 + pos.getIntOr(1, 0),
                        pos.getIntOr(2, 0) - zSize / 2, state);
            }
        }
        int x = -xSize / 2, z = -zSize / 2;
        positions = select(scene, x, x + xSize - 1, 65, 62 + ySize, z, z + zSize - 1, seed);
        if (positions.size() < 2) throw new IOException("结构内可听位置不足 " + structure);
    }

    /** 筛选有地板、有空气的位置；优先抽取有顶的位置，并沿水平方向拉开距离。 */
    static List<BlockPos> select(AcousticMlScene scene, int minX, int maxX, int minY, int maxY, int minZ, int maxZ, long seed) {
        var all = new ArrayList<BlockPos>();
        var roofed = new ArrayList<BlockPos>();
        var geometry = new AcousticGeometry(scene.world);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = minY; y <= maxY; y++) {
                    var pos = new BlockPos(x, y, z);
                    if (!scene.world.getBlockState(pos).isAir() || !scene.world.getBlockState(pos.above()).isAir()
                            || !scene.world.getBlockState(pos.below()).blocksMotion()) continue;
                    all.add(pos);
                    Vec3 point = pos.getCenter();
                    if (geometry.cast(point, point.relative(Direction.UP, 16), pos) != null) roofed.add(pos);
                }
            }
        }
        var selection = roofed.size() >= 5 ? roofed : all;
        if (selection.isEmpty()) return List.of();
        var random = new Random(seed);
        var result = new ArrayList<BlockPos>();
        result.add(selection.get(random.nextInt(selection.size())));
        for (int i = 0; i < 4; i++) {
            BlockPos farthest = null;
            double separation = 0;
            for (var candidate : selection) {
                double distance = result.stream().mapToDouble(pos -> pos.distSqr(candidate)).min().orElse(0);
                if (distance > separation) {
                    farthest = candidate;
                    separation = distance;
                }
            }
            if (farthest == null || separation < 2) break;
            result.add(farthest);
        }
        return result;
    }
}
