package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

/** 以区别明显的平面、立面和开口组合补足声学训练场景。 */
final class RoomAcousticLayout {
    /** 含真实原版方块碰撞的合成场景。 */
    final AcousticMlScene scene = new AcousticMlScene();
    /** 可用的声源和耳位都位于空气中，坐标取方块中心。 */
    final List<BlockPos> positions;

    /** 每个场景用独立种子变化材质、尺寸和多个测量位置。 */
    RoomAcousticLayout(String kind, long seed) {
        var random = new Random(seed);
        int extent = 8 + random.nextInt(6);
        int height = 70 + random.nextInt(7);
        Block[] surfaces = {Blocks.STONE, Blocks.COBBLESTONE, Blocks.OAK_PLANKS, Blocks.WHITE_WOOL,
                Blocks.GLASS, Blocks.SMOOTH_SANDSTONE, Blocks.DEEPSLATE_BRICKS};
        Block wall = surfaces[random.nextInt(surfaces.length)];
        Block floor = surfaces[random.nextInt(surfaces.length - 1)];
        switch (kind) {
            case "elbow", "dogleg" -> {
                shell(-extent, 3, 64, height, -3, 3, wall, floor);
                shell(-3, 3, 64, height, -extent, 3, wall, floor);
                fill(-2, 2, 65, height - 1, -2, 2, Blocks.AIR);
                fill(-3, -3, 65, height - 1, -2, 2, Blocks.AIR);
                fill(-2, 2, 65, height - 1, -3, -3, Blocks.AIR);
                if (kind.equals("dogleg")) {
                    shell(-3, extent, 64, height - 2, -extent - 3, -extent + 3, Blocks.DEEPSLATE, floor);
                    fill(-2, 2, 65, height - 3, -extent - 2, -extent + 4, Blocks.AIR);
                }
                positions = seats(-extent + 2, 66, 0, -4, 66, 0, 0, 66, 0, 0, 66, -5, 0, 66, -extent + 2);
            }
            case "courtyard", "arcade" -> {
                shell(-extent, extent, 64, height, -extent, extent, wall, floor);
                fill(-extent + 3, extent - 3, height, height, -extent + 3, extent - 3, Blocks.AIR);
                if (kind.equals("arcade")) {
                    for (int x = -extent + 2; x < extent; x += 4) {
                        fill(x, x, 65, height - 1, -extent + 3, -extent + 3, Blocks.STONE_BRICKS);
                        fill(x, x, 65, height - 1, extent - 3, extent - 3, Blocks.STONE_BRICKS);
                    }
                }
                positions = seats(0, 66, 0, 3, 66, 3, -extent + 1, 66, 1, extent - 1, 66, 0, -2, 66, -extent + 1);
            }
            case "pavilion" -> {
                fill(-extent, extent, 64, 64, -extent, extent, floor);
                fill(-extent, extent, height, height, -extent, extent, wall);
                for (int x : new int[]{-extent, extent}) {
                    for (int z : new int[]{-extent, extent}) fill(x, x + 1, 65, height - 1, z, z + 1, wall);
                }
                fill(-extent, -extent, 65, height - 1, -extent, 0, wall);
                positions = seats(0, 66, 0, 3, 66, -3, -extent + 2, 66, 2, 2, 66, extent - 1, -2, 66, -extent + 1);
            }
            case "pillared", "arena" -> {
                int top = kind.equals("arena") ? height + 7 : height + 2;
                shell(-extent, extent, 64, top, -extent - 3, extent + 3, wall, floor);
                for (int x : new int[]{-4, 4}) {
                    for (int z = -extent + 1; z < extent; z += 4) {
                        fill(x, x + 1, 65, top - 1, z, z, Blocks.STONE_BRICKS);
                    }
                }
                if (kind.equals("arena")) {
                    for (int step = 0; step < 4; step++) {
                        int edge = extent - step;
                        fill(-edge, edge, 68 - step, 68 - step, -extent - 2, -edge - 2, Blocks.STONE);
                        fill(-edge, edge, 68 - step, 68 - step, edge + 2, extent + 2, Blocks.STONE);
                    }
                }
                positions = seats(0, 66, 0, 1, 66, -6, -6, 66, -2, 2, 66, 7, 0, 69, extent + 1);
            }
            case "stacked", "shaft" -> {
                int top = height + 9;
                shell(-extent, extent, 64, top, -extent, extent, wall, floor);
                int deck = 70 + random.nextInt(3);
                int hole = kind.equals("shaft") ? 1 : 3;
                fill(-extent + 1, extent - 1, deck, deck, -extent + 1, extent - 1, floor);
                fill(-hole, hole, deck, deck, -hole, hole, Blocks.AIR);
                if (kind.equals("shaft")) {
                    fill(-extent + 2, extent - 2, deck + 5, deck + 5, -extent + 2, extent - 2, floor);
                    fill(-hole, hole, deck + 5, deck + 5, -hole, hole, Blocks.AIR);
                }
                positions = seats(-5, 66, 0, 5, 66, 3, 0, deck + 2, 0, -5, deck + 2, 3, 5, deck + 3, 2);
            }
            case "cavern", "terraced-cavern" -> {
                fill(-extent - 2, extent + 2, 61, height + 5, -extent - 2, extent + 2, Blocks.STONE);
                long phase = seed & 31;
                for (int x = -extent; x <= extent; x++) {
                    for (int z = -extent; z <= extent; z++) {
                        if (Math.hypot(x * .90, z) > extent) continue;
                        int bottom = 64 + (Math.abs(x) > 5 ? Math.floorMod(x + z, 3) : 0);
                        int roof = height + (int) Math.round(2 * Math.sin((x + phase) * .38) + 2 * Math.cos(z * .43));
                        if (kind.equals("terraced-cavern") && z > 2) roof += 4;
                        fill(x, x, bottom + 1, Math.max(69, roof), z, z, Blocks.AIR);
                    }
                }
                positions = seats(-4, 66, 0, 3, 66, 1, 0, 67, -4, 0, 66, 5, 3, 67, -3);
            }
            case "divided" -> {
                shell(-extent, extent, 64, height, -extent, extent, wall, floor);
                fill(-extent + 1, extent - 1, 65, height - 1, 0, 0, surfaces[random.nextInt(surfaces.length)]);
                fill(-3, -2, 65, 67, 0, 0, Blocks.AIR);
                fill(2, 4, 65, 66, 0, 0, Blocks.AIR);
                fill(-extent + 1, extent - 1, 65, 67, 4, 4, Blocks.OAK_FENCE);
                positions = seats(-4, 66, -4, -2, 66, -2, 3, 66, 2, 3, 66, 5, 0, 66, 5);
            }
            case "separated" -> {
                shell(-extent, 1, 64, height, -extent, extent, wall, floor);
                shell(1, extent, 64, height + 2, -extent, extent, surfaces[random.nextInt(surfaces.length)], floor);
                positions = seats(-4, 66, -4, 4, 66, -2, -2, 66, 2, 3, 66, 5, 0, 66, 5);
            }
            case "sparse-outside" -> {
                fill(-extent - 3, extent + 3, 64, 64, -extent - 3, extent + 3, floor);
                for (int i = 0; i < 7; i++) {
                    int x = random.nextInt(-extent, extent), z = random.nextInt(-extent, extent);
                    fill(x, x, 65, height - 2, z, z, Blocks.OAK_LOG);
                    if (i % 2 == 0) fill(x - 2, x + 2, height - 2, height - 2, z - 2, z + 2, wall);
                }
                positions = seats(0, 66, 0, 3, 66, -3, -extent + 2, 66, 2, 2, 66, extent - 1, -2, 66, -extent + 1);
            }
            default -> throw new IllegalArgumentException(kind);
        }
        for (BlockPos pos : positions) scene.put(pos.getX(), pos.getY(), pos.getZ(), Blocks.AIR);
    }

    private void shell(int x1, int x2, int y1, int y2, int z1, int z2, Block wall, Block floor) {
        RoomListeningFixtureTest.shell(scene, x1, x2, y1, y2, z1, z2, wall, floor);
    }

    private void fill(int x1, int x2, int y1, int y2, int z1, int z2, Block block) {
        for (int x = x1; x <= x2; x++) {
            for (int z = z1; z <= z2; z++) {
                for (int y = y1; y <= y2; y++) scene.put(x, y, z, block);
            }
        }
    }

    private static List<BlockPos> seats(int... coordinate) {
        return IntStream.range(0, coordinate.length / 3).mapToObj(i -> {
            int j = i * 3;
            return new BlockPos(coordinate[j], coordinate[j + 1], coordinate[j + 2]);
        }).toList();
    }

    Vec3 ear(int index) {
        return positions.get(index).getCenter().add(.17, .13, -.11);
    }
}
