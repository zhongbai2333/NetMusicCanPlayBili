package com.zhongbai233.net_music_can_play_bili.block;

import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.init.ModBlocks;
import com.zhongbai233.net_music_can_play_bili.testsupport.DeviceAdapterBootstrap;
import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import com.zhongbai233.net_music_can_play_bili.media.audio.SpeakerDirectivity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 覆盖六个安装面、两轴极限、结构变换和旧存档。 */
class SpeakerPoseTest {
    @BeforeAll
    static void initialize() {
        DeviceAdapterBootstrap.initialize();
    }

    private static Vector3f grille(SpeakerPose pose) {
        return pose.headTransform().transformDirection(new Vector3f(0, 0, -1));
    }

    @Test
    void grilleCanAimAnywhereWithAHorizontallyLevelCabinet() {
        for (var mount : AttachFace.values()) {
            for (var facing : Direction.Plane.HORIZONTAL) {
                var state = ModBlocks.SPEAKER.get().defaultBlockState().setValue(SpeakerBlock.MOUNT, mount).setValue(SpeakerBlock.FACING, facing);
                var rest = SpeakerPose.of(state, null);
                var pivot = rest.bearingTransform().transformPosition(new Vector3f(.5f, 9 / 16f, .5f));
                for (int yaw = -180; yaw < 180; yaw += 17) {
                    for (float pitch : new float[] {-90, -71, -30, 0, 24, 67, 90}) {
                        var direction = new Vector3f(0, 0, -1).rotateX((float) Math.toRadians(pitch)).rotateY((float) Math.toRadians(yaw));
                        var target = new Vec3(pivot.x + direction.x, pivot.y + direction.y, pivot.z + direction.z);
                        var aim = rest.aimAt(target, false);
                        var pose = SpeakerPose.of(state, aim);
                        assertEquals(1, grille(pose).dot(direction), 0.00001);
                        assertEquals(1, SpeakerDirectivity.axis(pose.emissionDirection()).toVector3f().dot(direction), .00003);
                        var cabinetUp = pose.headTransform().transformDirection(new Vector3f(0, 1, 0));
                        var wireUp = SpeakerDirectivity.unpack(pose.emissionDirection()).up().toVector3f();
                        assertEquals(1, Math.abs(wireUp.dot(cabinetUp)), .0001);
                        assertEquals(0, pose.headTransform().transformDirection(new Vector3f(1, 0, 0)).y, 0.00001);
                    }
                }
            }
        }
    }

    @Test
    void oldFacingsAndStructureTransformsKeepTheirVisibleDirections() {
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            CompoundTag properties = new CompoundTag();
            properties.putString("facing", facing.getSerializedName());
            properties.putString("activated", "true");
            CompoundTag tag = new CompoundTag();
            tag.putString("Name", ModBlocks.SPEAKER.getId().toString());
            tag.put("Properties", properties);
            var old = NbtUtils.readBlockState(BuiltInRegistries.BLOCK, tag);
            assertSame(old, BlockState.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow());
            assertEquals(AttachFace.FLOOR, old.getValue(SpeakerBlock.MOUNT));
            assertTrue(old.getValue(SpeakerBlock.ACTIVATED));
            assertEquals(1, grille(SpeakerPose.of(old, null)).dot(facing.getOpposite().getUnitVec3f()), 0.00001);
            for (var mount : AttachFace.values()) {
                var state = old.setValue(SpeakerBlock.MOUNT, mount);
                var angles = new Vec2(37, -24);
                var front = grille(SpeakerPose.of(state, angles));
                assertTrue(new Vector3f(-front.z, front.y, front.x).distance(
                        grille(SpeakerPose.of(state.rotate(Rotation.CLOCKWISE_90), angles))) < .00001);
                assertTrue(new Vector3f(-front.x, front.y, front.z).distance(
                        grille(SpeakerPose.of(state.mirror(Mirror.FRONT_BACK), angles))) < .00001);
                assertTrue(new Vector3f(front.x, front.y, -front.z).distance(
                        grille(SpeakerPose.of(state.mirror(Mirror.LEFT_RIGHT), angles))) < .00001);
            }
        }
    }

    @Test
    void savedAimAndClientModelDataSurviveReloadAndInvalidAnglesFallBack() {
        var state = ModBlocks.SPEAKER.get().defaultBlockState();
        var source = new SpeakerBlockEntity(BlockPos.ZERO, state);
        source.aimAt(new Vec3(2, -4, 1));
        var registry = PlatformBootstrap.registries();
        var saved = source.saveWithoutMetadata(registry);
        var copy = new SpeakerBlockEntity(BlockPos.ZERO, state);
        copy.loadCustomOnly(TagValueInput.create(ProblemReporter.DISCARDING, registry, saved));
        assertTrue(source.getAim().equals(copy.getModelData().get(SpeakerBlockEntity.AIM)));
        saved.putFloat("SwivelYaw", Float.NaN);
        copy.loadCustomOnly(TagValueInput.create(ProblemReporter.DISCARDING, registry, saved));
        assertNull(copy.getAim());
        assertNull(copy.getModelData().get(SpeakerBlockEntity.AIM));
    }

    @Test
    void seatAimAndTrimArePreviewedWithoutMutationAndPersistInASingleRevision() {
        var state = ModBlocks.SPEAKER.get().defaultBlockState().setValue(SpeakerBlock.MOUNT, AttachFace.WALL);
        var box = new SpeakerBlockEntity(new BlockPos(8, 65, 4), state);
        var angles = box.aimFor(new Vec3(-4.5, -2, 5.5));
        var registry = PlatformBootstrap.registries();
        assertNull(box.getAim());
        box.applySeatCalibration(2.5f, angles, 34985);
        box.applySeatCalibration(2.5f, angles, 34985);
        var tag = box.saveWithoutMetadata(registry);
        assertEquals(1, tag.getLongOr("AudioEndpointRevision", 0));
        var loaded = new SpeakerBlockEntity(box.getBlockPos(), state);
        loaded.loadCustomOnly(TagValueInput.create(ProblemReporter.DISCARDING, registry, tag));
        assertTrue(angles.equals(loaded.getAim()));
        assertEquals(2.5f, loaded.getCalibrationDb());
        loaded.setCalibrationDb(0);
        assertEquals(34985, loaded.getSeatDelayMicros());
        assertTrue(angles.equals(loaded.getAim()));
        tag.remove("SeatDelayMicros");
        loaded.loadCustomOnly(TagValueInput.create(ProblemReporter.DISCARDING, registry, tag));
        assertEquals(0, loaded.getSeatDelayMicros());
        loaded.applySeatCalibration(2.5f, angles, 34985);
        loaded.setChannelIndex(0);
        assertEquals(0, loaded.getSeatDelayMicros());
    }
}
