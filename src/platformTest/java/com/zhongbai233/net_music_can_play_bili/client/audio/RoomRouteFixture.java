package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.Random;

/** 可复算的双空间地图，开放状态仅在隔板上开孔。 */
record RoomRouteFixture(String kind, AcousticMlScene scene, BlockPos source, Vec3 ear, BlockPos min, BlockPos max) {
    /** 前 60 张地图和已经交付的盲听保持相同坐标与材质。 */
    static RoomRouteFixture create(int index, boolean open) {
        var rng = new Random(75133L + index * 119L);
        String kind = switch (index % 3) {
            case 0 -> "sky-opening";
            case 1 -> "bent-aperture";
            default -> "two-bends";
        };
        int depth = 5 + rng.nextInt(5);
        int width = 5 + rng.nextInt(2);
        int roof = 69 + rng.nextInt(3);
        int side = index % 2 == 0 ? 1 : -1;
        int aperture = index < 60 ? 1 + index % 3 : rng.nextInt(1, 4);
        Block[] walls = {Blocks.STONE, Blocks.DEEPSLATE_BRICKS, Blocks.COBBLESTONE, Blocks.OAK_PLANKS};
        Block wall = walls[index % walls.length];
        int offset = index < 60 ? 2 : rng.nextInt(2, 5);
        var scene = new AcousticMlScene();
        RoomListeningFixtureTest.shell(scene, -width, width, 64, roof, -depth, depth, wall, Blocks.STONE);
        int partition = -side;
        fill(scene, partition, partition, 65, roof - 1, 1 - depth, depth - 1, wall);
        if (kind.equals("sky-opening")) {
            int left = side == 1 ? 1 : 1 - width;
            int right = side == 1 ? width - 1 : -1;
            fill(scene, left, right, roof, roof, -depth + 1, depth - 1, Blocks.AIR);
        }
        if (kind.equals("two-bends")) {
            int baffle = 2 * side;
            fill(scene, baffle, baffle, 65, roof - 1, 1 - depth, depth - 1, wall);
            fill(scene, baffle, baffle, 65, 66, 1 - depth, 2 - depth, Blocks.AIR);
        }
        if (open) fill(scene, partition, partition, 65, 65 + aperture, depth - aperture, depth - 1, Blocks.AIR);
        var source = new BlockPos(side * -3, 66, offset - depth);
        Vec3 ear = new BlockPos(4 * side, 66, 2 - depth).getCenter().add(.11, 0, .12);
        return new RoomRouteFixture(kind, scene, source, ear,
                new BlockPos(-width - 2, 62, -depth - 2), new BlockPos(width + 2, roof + 3, depth + 2));
    }

    private static void fill(AcousticMlScene scene, int x1, int x2, int y1, int y2, int z1, int z2, Block block) {
        for (int x = x1; x <= x2; x++) {
            for (int z = z1; z <= z2; z++) {
                for (int y = y1; y <= y2; y++) scene.put(x, y, z, block);
            }
        }
    }
}
