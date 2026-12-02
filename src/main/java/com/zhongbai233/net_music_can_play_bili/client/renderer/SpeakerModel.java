package com.zhongbai233.net_music_can_play_bili.client.renderer;

import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.zhongbai233.net_music_can_play_bili.block.SpeakerBlock;
import com.zhongbai233.net_music_can_play_bili.block.SpeakerPose;
import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.SimpleModelWrapper;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.geometry.QuadCollection;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.neoforged.neoforge.client.model.DynamicBlockStateModel;
import net.neoforged.neoforge.client.model.quad.MutableQuad;
import org.joml.Matrix4f;

import java.util.List;

/** 区块构网时旋转音箱网格；同一姿态可复用，镜头移动时不逐台提交模型。 */
final class SpeakerModel implements DynamicBlockStateModel {
    private final BlockStateModelPart mount;
    private final BlockStateModelPart wallArm;
    private final BlockStateModelPart yoke;
    private final BlockStateModelPart head;
    private final LoadingCache<SpeakerPose, List<BlockStateModelPart>> meshes;

    SpeakerModel(BlockStateModelPart mount, BlockStateModelPart wallArm, BlockStateModelPart yoke, BlockStateModelPart head) {
        this.mount = mount;
        this.wallArm = wallArm;
        this.yoke = yoke;
        this.head = head;
        meshes = CacheBuilder.newBuilder().maximumSize(128).build(CacheLoader.from(this::bakePose));
    }

    @Override
    public void collectParts(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random, List<BlockStateModelPart> parts) {
        parts.addAll(meshes.getUnchecked(pose(level, pos, state)));
    }

    @Override
    public Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
        return meshes.getUnchecked(pose(level, pos, state));
    }

    private static SpeakerPose pose(BlockAndTintGetter level, BlockPos pos, BlockState state) {
        return state.hasProperty(SpeakerBlock.MOUNT) ? SpeakerPose.of(state, level.getModelData(pos).get(SpeakerBlockEntity.AIM))
                : new SpeakerPose(AttachFace.FLOOR, Direction.SOUTH, 0, 0);
    }

    private List<BlockStateModelPart> bakePose(SpeakerPose pose) {
        var base = transform(mount, pose.mountTransform());
        var fork = transform(yoke, pose.yokeTransform());
        var cabinet = transform(head, pose.headTransform());
        return pose.mount() == AttachFace.WALL ? List.of(base, transform(wallArm, pose.bearingTransform()), fork, cabinet)
                : List.of(base, fork, cabinet);
    }

    private static BlockStateModelPart transform(BlockStateModelPart part, Matrix4f matrix) {
        var result = new QuadCollection.Builder();
        var scratch = new MutableQuad();
        appendFaces(part.getQuads(null), result, matrix, scratch);
        for (Direction side : Direction.values()) appendFaces(part.getQuads(side), result, matrix, scratch);
        return new SimpleModelWrapper(result.build(), part.useAmbientOcclusion(), part.particleMaterial());
    }

    private static void appendFaces(List<BakedQuad> faces, QuadCollection.Builder result, Matrix4f matrix, MutableQuad scratch) {
        for (BakedQuad face : faces) {
            scratch.setFrom(face).transform(matrix).setDirection(Direction.rotate(matrix, face.direction()));
            result.addUnculledFace(scratch.toBakedQuad());
        }
    }

    @Override
    public Material.Baked particleMaterial() {
        return head.particleMaterial();
    }

    @Override
    public int materialFlags() {
        return mount.materialFlags() | wallArm.materialFlags() | yoke.materialFlags() | head.materialFlags();
    }
}
