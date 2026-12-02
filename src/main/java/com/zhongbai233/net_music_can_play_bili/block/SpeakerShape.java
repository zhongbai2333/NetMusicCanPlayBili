package com.zhongbai233.net_music_can_play_bili.block;

import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.ArrayVoxelShape;
import net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Intersectionf;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;

/** 用随模组打包的三个刚体计算选中和碰撞轮廓；服务端和客户端使用同一份原始几何。 */
final class SpeakerShape extends ArrayVoxelShape {
    private static final double[] GRID = IntStream.rangeClosed(0, 16).mapToDouble(i -> i / 16.0).toArray();
    private static final List<AABB> MOUNT = boxes("mount");
    private static final List<AABB> WALL_ARM = boxes("wall_arm");
    private static final List<AABB> YOKE = boxes("yoke");
    private static final List<AABB> HEAD = boxes("head");
    private static final LoadingCache<SpeakerPose, VoxelShape> CACHE = CacheBuilder.newBuilder()
            .maximumSize(256).build(CacheLoader.from(SpeakerShape::build));

    private SpeakerShape(BitSetDiscreteVoxelShape cells) {
        super(cells, GRID, GRID, GRID);
    }

    static VoxelShape forPose(SpeakerPose pose) {
        return CACHE.getUnchecked(pose);
    }

    private static List<AABB> boxes(String section) {
        String file = "/assets/net_music_can_play_bili/models/block/speaker_" + section + ".json";
        try (var reader = new InputStreamReader(Objects.requireNonNull(SpeakerShape.class.getResourceAsStream(file), file),
                StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("elements").asList().stream().map(element -> {
                var cube = element.getAsJsonObject();
                JsonArray a = cube.getAsJsonArray("from"), b = cube.getAsJsonArray("to");
                return new AABB(a.get(0).getAsDouble() / 16, a.get(1).getAsDouble() / 16, a.get(2).getAsDouble() / 16,
                        b.get(0).getAsDouble() / 16, b.get(1).getAsDouble() / 16, b.get(2).getAsDouble() / 16);
            }).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(file, e);
        }
    }

    private static VoxelShape build(SpeakerPose pose) {
        var cells = new BitSetDiscreteVoxelShape(16, 16, 16);
        fill(cells, MOUNT, pose.mountTransform());
        if (pose.mount() == AttachFace.WALL) fill(cells, WALL_ARM, pose.bearingTransform());
        fill(cells, YOKE, pose.yokeTransform());
        fill(cells, HEAD, pose.headTransform());
        return new SpeakerShape(cells);
    }

    /** 用分离轴测试标出与倾斜零件相交的像素格，空出的叉架间隙仍然可以穿过。 */
    private static void fill(BitSetDiscreteVoxelShape cells, List<AABB> boxes, Matrix4f transform) {
        var xAxis = new Vector3f(1, 0, 0);
        var yAxis = new Vector3f(0, 1, 0);
        var zAxis = new Vector3f(0, 0, 1);
        var right = transform.transformDirection(xAxis, new Vector3f());
        var up = transform.transformDirection(yAxis, new Vector3f());
        var back = transform.transformDirection(zAxis, new Vector3f());
        var pixel = new Vector3f();
        var halfPixel = new Vector3f(0.5f / 16 - 0.000001f);
        for (AABB box : boxes) {
            var low = new Vector3f();
            var high = new Vector3f();
            transform.transformAab((float) box.minX, (float) box.minY, (float) box.minZ,
                    (float) box.maxX, (float) box.maxY, (float) box.maxZ, low, high);
            var center = transform.transformPosition(box.getCenter().toVector3f());
            var half = new Vector3f((float) box.getXsize(), (float) box.getYsize(), (float) box.getZsize()).mul(0.5f);
            for (int x = Math.max(0, Mth.floor(low.x * 16)); x < Math.min(16, Mth.ceil(high.x * 16)); x++) {
                for (int y = Math.max(0, Mth.floor(low.y * 16)); y < Math.min(16, Mth.ceil(high.y * 16)); y++) {
                    for (int z = Math.max(0, Mth.floor(low.z * 16)); z < Math.min(16, Mth.ceil(high.z * 16)); z++) {
                        pixel.set(x + 0.5f, y + 0.5f, z + 0.5f).mul(1 / 16f);
                        if (Intersectionf.testObOb(center, right, up, back, half, pixel, xAxis, yAxis, zAxis, halfPixel)) {
                            cells.fill(x, y, z);
                        }
                    }
                }
            }
        }
    }
}
