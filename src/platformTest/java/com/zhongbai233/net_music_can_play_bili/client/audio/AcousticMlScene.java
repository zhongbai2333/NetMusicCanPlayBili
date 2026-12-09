package com.zhongbai233.net_music_can_play_bili.client.audio;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.Random;

/** 给无界面的声学实验提供真实方块形状、固定种子场景和读取计数。 */
final class AcousticMlScene {
    /** 仅地图涉及到的区块需要存放内容，其余返回同一个空区块。 */
    private final Long2ObjectOpenHashMap<AcousticMlChunk> chunks = new Long2ObjectOpenHashMap<>();
    /** 使用实际碰撞形状的世界读入口。 */
    final LevelReader world;
    /** 自上次清零以来的方块读取次数。 */
    long blockReads;

    /** 空场景保留原版区块读取，供固定几何的声学对照复用。 */
    AcousticMlScene() {
        var empty = new AcousticMlChunk(ChunkPos.ZERO, this);
        world = (LevelReader) Proxy.newProxyInstance(LevelReader.class.getClassLoader(), new Class<?>[]{LevelReader.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getChunk" -> chunks.getOrDefault(ChunkPos.pack((int) args[0], (int) args[1]), empty);
                    case "getBlockState" -> chunks.getOrDefault(ChunkPos.pack((BlockPos) args[0]), empty)
                            .getBlockState((BlockPos) args[0]);
                    case "getHeight" -> empty.getHeight();
                    case "getMinY" -> empty.getMinY();
                    case "isClientSide" -> true;
                    default -> {
                        if (!method.isDefault()) throw new UnsupportedOperationException(method.toString());
                        yield InvocationHandler.invokeDefault(proxy, method, args);
                    }
                });
    }

    /** 各场景生成不同宽高、随机布置和材质。类型 6 只用于评估。 */
    AcousticMlScene(int family, long seed) {
        this();
        var random = new Random(seed);

        int width = family == 1 ? 3 + random.nextInt(2) : 6 + random.nextInt(4);
        int length = family == 1 || family == 2 ? 12 + random.nextInt(4) : 7 + random.nextInt(4);
        int ceiling = 68 + random.nextInt(family == 6 ? 6 : 4);
        Block[] materials = {Blocks.STONE, Blocks.COBBLESTONE, Blocks.OAK_PLANKS, Blocks.WHITE_WOOL, Blocks.GLASS};
        Block floor = materials[random.nextInt(4)];
        Block wall = materials[random.nextInt(materials.length)];
        Block roof = materials[random.nextInt(4)];
        boolean outside = family == 3;
        boolean hasShelter = outside && random.nextBoolean();
        for (int x = -width; x <= width; x++) {
            for (int z = -length; z <= length; z++) {
                put(x, 64, z, floor);
                if (!outside || hasShelter && x <= -width + 2 && z < 0) {
                    int y = ceiling + (family == 6 && (x < -2 || z > 3) ? 3 : 0);
                    put(x, y, z, roof);
                    if (!outside && (Math.abs(x) == width || Math.abs(z) == length)) {
                        for (int wallY = 65; wallY < y; wallY++) put(x, wallY, z, wall);
                    }
                }
            }
        }
        if (hasShelter) {
            for (int z = -length; z < -1; z++) {
                for (int y = 65; y < 69; y++) put(-width, y, z, wall);
            }
        }
        if (family == 2 || family == 4 || family == 6) {
            int partition = family == 2 ? -2 : -3;
            Block panel = family == 6 ? Blocks.COBBLED_DEEPSLATE : materials[random.nextInt(4)];
            for (int x = 1 - width; x < width; x++) {
                for (int y = 65; y < ceiling; y++) put(x, y, partition, panel);
            }
            doorway(0, partition, true);
            doorway(-2, partition, random.nextBoolean());
        }
        if (family == 4 || family == 5 || family == 6) {
            Block[] obstacles = {Blocks.STONE, Blocks.OAK_FENCE, Blocks.GLASS_PANE, Blocks.STONE_SLAB, Blocks.WHITE_WOOL};
            for (int i = 0; i < 18; i++) {
                int x = random.nextInt(1 - width, width);
                int z = random.nextInt(1 - length, length);
                if (Math.abs(x) < 2 || z == -3) continue;
                Block block = obstacles[random.nextInt(obstacles.length)];
                put(x, 65, z, block);
                if (random.nextBoolean()) put(x, 66, z, block);
            }
        }
    }

    /** 在隔墙原位切换真实的上下门板碰撞形状。 */
    void doorway(int x, int z, boolean open) {
        var lower = Blocks.OAK_DOOR.defaultBlockState()
                .setValue(DoorBlock.FACING, Direction.NORTH).setValue(DoorBlock.OPEN, open);
        put(x, 65, z, lower);
        put(x, 66, z, lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
    }

    void put(int x, int y, int z, Block block) {
        put(x, y, z, block.defaultBlockState());
    }

    /** 用原版含属性的方块状态填充无界面声学场景。 */
    void put(int x, int y, int z, BlockState state) {
        int chunkX = x >> 4, chunkZ = z >> 4;
        var chunk = chunks.computeIfAbsent(ChunkPos.pack(chunkX, chunkZ),
                key -> new AcousticMlChunk(new ChunkPos(chunkX, chunkZ), this));
        chunk.put(x, y, z, state);
    }

    /** 保持音箱在场景纵深内，并给地图里的发声位置引入变化。 */
    BlockPos speaker(int index) {
        return new BlockPos(index % 3 - 1, 65, -7 + index % 3);
    }

    /** 一个场景内移动耳位，覆盖近墙、跨隔墙及离轴位置。 */
    Vec3 listener(int index) {
        double[] x = {-1.35, .51, 1.18, -1.65, .05, 1.25};
        double[] z = {-.8, 1.4, 3.15, -.15, 5.2, -3.8};
        return new Vec3(x[index], 65.35 + .27 * (index % 4), z[index]);
    }
}
