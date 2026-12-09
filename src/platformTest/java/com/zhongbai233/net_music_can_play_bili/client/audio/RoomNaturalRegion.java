package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.util.Mth;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.storage.RegionFileVersion;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 只读复制本地开发存档的自然地表和地下剖面，始终留作独立评估。 */
final class RoomNaturalRegion {
    /** Anvil 区域头和压缩区块的只读快照。 */
    private final ByteBuffer region;

    private RoomNaturalRegion(Path file) throws IOException {
        region = ByteBuffer.wrap(Files.readAllBytes(file)).asReadOnlyBuffer();
        if (region.capacity() < 8192) throw new IOException("区域文件头不完整");
    }

    /** 导出同一存档中隔开的地表和洞穴切片，采样只访问已复制的方块。 */
    static List<String> export(Path output, Path file) throws IOException {
        return export(output, file, "worldtest", "world", 4);
    }

    /** 不同区域使用独立标识，将真实地形的训练、校准和留出切片隔开。 */
    static List<String> export(Path output, Path file, String split, String prefix, int perType) throws IOException {
        var rows = new ArrayList<String>();
        for (var pose : poses(file, split, prefix, perType)) {
            RoomLearningDatasetTest.export(output, pose.id(), pose.scene(), pose.speaker(), pose.ear(), pose.rays(), pose.seed());
            rows.add(RoomGeneralizationDatasetTest.row(pose.id(), split, pose.cave() ? "world-cave" : "world-surface",
                    "static", pose.rays(), pose.map(), pose.step()));
        }
        return rows;
    }

    /** 保留采样位置和真实复制边界，便于复用冻结的高采样标签。 */
    static List<RoomRegionPose> poses(Path file, String split, String prefix, int perType) throws IOException {
        var reader = new RoomNaturalRegion(file);
        var centers = new ArrayList<BlockPos>();
        for (int z = 3; z < 29; z++) {
            for (int x = 3; x < 29; x++) {
                if (reader.complete(x, z)) centers.add(new BlockPos(x, 0, z));
            }
        }
        Collections.shuffle(centers, new Random(8323315));
        var poses = new ArrayList<RoomRegionPose>();
        var used = new ArrayList<BlockPos>();
        int index = 0;
        for (boolean cave : new boolean[]{false, true}) {
            int exported = 0;
            for (BlockPos center : centers) {
                if (used.stream().anyMatch(previous -> previous.distSqr(center) < 18)) continue;
                int minY = cave ? -42 : 49;
                int maxY = cave ? 20 : 113;
                var scene = reader.crop(center.getX(), center.getZ(), minY, maxY);
                var seats = RoomVanillaLayout.select(scene, -10, 10, 45, 38 + maxY - minY, -10, 10, 37219L + index);
                if (seats.size() < 4) continue;
                var geometry = new AcousticGeometry(scene.world);
                var ear = seats.getFirst();
                var point = ear.getCenter();
                if (cave && geometry.cast(point, point.add(0, 13, 0), ear) == null) continue;
                used.add(center);
                String map = prefix + (cave ? "-cave-" : "-surface-") + index;
                int rays = split.equals("train") ? 8192 : 16_384;
                for (int seat = 0; seat < 2; seat++) {
                    var speaker = seats.get(seat + 1);
                    var listener = (seat == 0 ? ear : seats.get(3)).getCenter().add(.23, .13, .17);
                    String name = map + "-seat-" + seat;
                    poses.add(new RoomRegionPose(name, map, scene, speaker, listener, cave, rays, 31998821L + index * 39 + seat, seat,
                            new BlockPos(-40, 42, -40), new BlockPos(39, 42 + maxY - minY, 39)));
                }
                index++;
                if (++exported == perType) break;
            }
            if (split.equals("worldtest")) assertEquals(perType, exported);
            if (split.equals("worldfresh")) assertTrue(exported > 0);
            if (exported < perType) {
                System.out.printf(Locale.ROOT, "ROOM_GENERALIZATION_TERRAIN region=%s cave=%s usable=%d/%d%n",
                        file.getFileName(), cave, exported, perType);
            }
        }
        return poses;
    }

    private boolean complete(int centerX, int centerZ) {
        for (int x = centerX - 2; x <= centerX + 2; x++) {
            for (int z = centerZ - 2; z <= centerZ + 2; z++) {
                if (region.getInt(4 * (x + 32 * z)) == 0) return false;
            }
        }
        return true;
    }

    private AcousticMlScene crop(int chunkX, int chunkZ, int low, int high) throws IOException {
        var scene = new AcousticMlScene();
        for (int z = -2; z <= 2; z++) {
            for (int x = -2; x <= 2; x++) {
                var chunk = readChunk(chunkX + x, chunkZ + z);
                var sections = chunk.getListOrEmpty("sections");
                for (int index = 0; index < sections.size(); index++) {
                    var section = sections.getCompoundOrEmpty(index);
                    int height = section.getIntOr("Y", 0) * 16;
                    if (height > high || height + 15 < low) continue;
                    var storage = section.getCompoundOrEmpty("block_states");
                    var palette = storage.getListOrEmpty("palette");
                    if (palette.isEmpty()) continue;
                    BlockState[] states = new BlockState[palette.size()];
                    for (int i = 0; i < states.length; i++) {
                        states[i] = NbtUtils.readBlockState(BuiltInRegistries.BLOCK, palette.getCompoundOrEmpty(i));
                    }
                    if (states.length == 1 && states[0].isAir()) continue;
                    SimpleBitStorage bits = states.length > 1 ? new SimpleBitStorage(Math.max(4, Mth.ceillog2(states.length)),
                            4096, storage.getLongArray("data").orElseThrow()) : null;
                    for (int i = 0; i < 4096; i++) {
                        int blockY = height + (i >>> 8);
                        if (blockY < low || blockY > high) continue;
                        BlockState state = states[bits == null ? 0 : bits.get(i)];
                        if (!state.isAir()) scene.put(x * 16 + (i & 15) - 8, blockY - low + 42,
                                z * 16 + ((i >>> 4) & 15) - 8, state);
                    }
                }
            }
        }
        return scene;
    }

    private CompoundTag readChunk(int x, int z) throws IOException {
        int location = region.getInt(4 * (x + 32 * z));
        int offset = (location >>> 8) * 4096;
        if (offset < 8192 || offset > region.capacity() - 5) throw new IOException("区域中存在缺失区块");
        int length = region.getInt(offset);
        int format = Byte.toUnsignedInt(region.get(offset + 4));
        var compression = RegionFileVersion.fromId(format);
        if (length < 1 || length > region.capacity() - offset - 4 || compression == null) {
            throw new IOException("区域中存在缺失或外置区块");
        }
        var bytes = new byte[length - 1];
        region.get(offset + 5, bytes);
        try (var decoded = new DataInputStream(compression.wrap(new ByteArrayInputStream(bytes)))) {
            return NbtIo.read(decoded, NbtAccounter.create(32 * 1024 * 1024));
        }
    }
}
