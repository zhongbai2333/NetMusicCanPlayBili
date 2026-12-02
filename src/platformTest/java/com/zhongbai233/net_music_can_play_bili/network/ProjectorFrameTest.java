package com.zhongbai233.net_music_can_play_bili.network;

import com.zhongbai233.net_music_can_play_bili.blockentity.LyricProjectorBlockEntity;
import com.zhongbai233.net_music_can_play_bili.blockentity.ProjectionFrame;
import com.zhongbai233.net_music_can_play_bili.blockentity.ProjectorPlacement;
import com.zhongbai233.net_music_can_play_bili.blockentity.VideoProjectorBlockEntity;
import com.zhongbai233.net_music_can_play_bili.client.ProjectionSelectionPlane;
import com.zhongbai233.net_music_can_play_bili.init.ModBlocks;
import com.zhongbai233.net_music_can_play_bili.init.ModItems;
import com.zhongbai233.net_music_can_play_bili.item.ProjectorBlockItem;
import com.zhongbai233.net_music_can_play_bili.link.AudioPlaybackIndexSavedData;
import com.zhongbai233.net_music_can_play_bili.testsupport.DeviceAdapterBootstrap;
import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.PacketDistributor;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 使用正式几何、编解码器、存档与处理器验证框选，平台世界和玩家用测试替身。 */
class ProjectorFrameTest {
    private final BlockPos device = new BlockPos(12, 80, -6);

    @BeforeAll
    static void bootstrap() {
        DeviceAdapterBootstrap.initialize();
    }

    @Test
    void fourWallsAndReversedCornersUseTheSameScreen() {
        for (Direction face : Direction.Plane.HORIZONTAL) {
            Vec3 hit = new Vec3(11, 81, -6);
            var first = ProjectionSelectionPlane.wall(hit, face);
            var delta = first.right().scale(7).add(0, 3, 0);
            Vec3 opposite = first.origin().add(delta);
            Vec3 eye = opposite.add(first.normal().scale(6));
            Vec3 corner = first.corner(eye, first.normal().reverse());
            assertNotNull(corner);
            var frame = first.frame(device, corner);
            assertTrue(frame.isValid());
            assertEquals(7, frame.width(), 0.0001);
            assertEquals(3, frame.screenHeight(), 0.0001);
            assertEquals(frame, ProjectionSelectionPlane.wall(hit.add(delta), face).frame(device, first.origin()));
            var normal = new Vec3(Math.sin(Math.toRadians(frame.yaw())), 0, Math.cos(Math.toRadians(frame.yaw())));
            assertEquals(1, normal.dot(first.normal()), 0.0001);
            assertNull(first.corner(eye, first.right()));
            assertNull(first.corner(eye, first.normal()));
        }
    }

    @Test
    void freeStandingScreenFacesViewerAndWideVideoFitsPortraitArea() {
        var plane = ProjectionSelectionPlane.air(new Vec3(2.75, 81.2, 3.5), 47);
        Vec3 opposite = plane.origin().add(plane.right().scale(-2.24)).add(0, 5.21, 0);
        var eye = opposite.add(plane.normal().scale(7));
        var frame = plane.frame(device, plane.corner(eye, plane.normal().reverse()));
        assertTrue(frame.isValid());
        assertEquals(2, frame.width(), 0.0001);
        assertEquals(5, frame.screenHeight(), 0.0001);
        double scale = ProjectionFrame.fittedScale(5 / ProjectionFrame.BASE_HEIGHT, 0.4F, 16.0 / 9);
        assertEquals(2, ProjectionFrame.BASE_HEIGHT * scale * 16 / 9, 0.0001);
        assertEquals(1, ProjectionFrame.fittedScale(1, 0, 3));
        assertEquals(1, ProjectionFrame.fittedScale(1, 2, 0.5));
        assertFalse(new ProjectionFrame(0, 0, 0, 0, Float.NaN, 5).isValid());
        assertFalse(new ProjectionFrame(0, 0, 0, 0, 0, 5).isValid());
        assertFalse(new ProjectionFrame(65, 0, 0, 0, 1, 1).isValid());
        assertTrue(frame.cornerWithinReach(device, eye));
        assertFalse(frame.cornerWithinReach(device, eye.add(0, 150, 0)));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void bothDevicesLoadLegacyTagsAndKeepFramedGeometryAndPlaybackSettings(boolean lyrics) {
        BlockEntity target = makeDevice(lyrics);
        load(target, new CompoundTag());
        var geometry = (ProjectorPlacement) target;
        assertEquals(0, geometry.getFrameAspect());
        if (target instanceof LyricProjectorBlockEntity lyric) {
            lyric.setProjectionMode(2);
            lyric.setAllowAi(true);
        } else {
            ((VideoProjectorBlockEntity) target).setProjectionBrightness(0.35F);
        }
        var frame = new ProjectionFrame(-6, 4, 3, 270, 8, 3);
        geometry.applyFrame(frame);
        BlockEntity restored = makeDevice(lyrics);
        load(restored, target.saveWithoutMetadata(PlatformBootstrap.registries()));
        var saved = (ProjectorPlacement) restored;
        assertEquals(8 / 3f, saved.getFrameAspect());
        assertEquals(3, saved.getProjectionScale() * ProjectionFrame.BASE_HEIGHT, 0.0001);
        assertEquals(-6, saved.getProjectionDistanceX());
        assertEquals(4, saved.getProjectionHeight());
        assertEquals(3, saved.getProjectionDistanceZ());
        assertEquals(270, saved.getProjectionYaw());
        if (restored instanceof LyricProjectorBlockEntity lyric) {
            assertTrue(lyric.getAllowAi());
            assertEquals(2, lyric.getProjectionMode());
        } else {
            assertEquals(0.35F, ((VideoProjectorBlockEntity) restored).getProjectionBrightness());
        }
    }

    @Test
    void serverAcceptsWalkingFromDeviceButRejectsUnopenedCanceledAndReplacedTargets() {
        var player = mock(ServerPlayer.class);
        var level = mock(ServerLevel.class);
        var context = mock(IPayloadContext.class);
        when(context.player()).thenReturn(player);
        when(player.level()).thenReturn(level);
        when(player.isAlive()).thenReturn(true);
        when(player.getEyePosition()).thenReturn(device.getCenter().add(20, 1, 0));
        when(player.mayBuild()).thenReturn(true);
        when(player.mayInteract(level, device)).thenReturn(true);
        when(level.hasChunkAt(device)).thenReturn(true);
        var video = mock(VideoProjectorBlockEntity.class);
        when(level.getBlockEntity(device)).thenReturn(video);
        when(player.position()).thenReturn(device.getCenter());
        var frame = new ProjectionFrame(20, 3, 0, 90, 9, 4);
        var open = new ProjectorFramePacket(device, false, Optional.empty());
        var apply = new ProjectorFramePacket(device, false, Optional.of(frame));
        var cancel = new ProjectorFramePacket(device, true, Optional.empty());
        for (var packet : new ProjectorFramePacket[]{open, apply, cancel}) {
            assertEquals(packet, PacketCodecFixture.roundTrip(ProjectorFramePacket.STREAM_CODEC, packet));
        }
        ProjectorFramePacket.handle(apply, context);
        ProjectorFramePacket.handle(open, context);
        ProjectorFramePacket.handle(cancel, context);
        ProjectorFramePacket.handle(apply, context);
        verify(video, never()).applyFrame(any());
        ProjectorFramePacket.handle(open, context);
        when(player.position()).thenReturn(device.getCenter().add(20, 0, 0));
        ProjectorFramePacket.handle(apply, context);
        verify(video).applyFrame(frame);
        ProjectorFramePacket.handle(open, context);
        ProjectorFramePacket.handle(apply, context);
        verify(video, times(1)).applyFrame(any());
        when(player.position()).thenReturn(device.getCenter());
        ProjectorFramePacket.handle(open, context);
        var replacement = mock(VideoProjectorBlockEntity.class);
        when(level.getBlockEntity(device)).thenReturn(replacement);
        ProjectorFramePacket.handle(apply, context);
        verify(replacement, never()).applyFrame(any());
        ProjectorFramePacket.handle(open, context);
        when(player.mayBuild()).thenReturn(false);
        ProjectorFramePacket.handle(apply, context);
        verify(replacement, never()).applyFrame(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void nativePlacementConsumesOneItemAndOnlyConfirmsTheCommittedProjector(boolean lyrics) {
        var player = mock(ServerPlayer.class);
        var level = mock(ServerLevel.class);
        var hand = lyrics ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        var item = (ProjectorBlockItem) (lyrics ? ModItems.LYRIC_PROJECTOR.get() : ModItems.VIDEO_PROJECTOR.get());
        var stack = new ItemStack(item, 4);
        var place = mock(BlockPlaceContext.class);
        when(place.getPlayer()).thenReturn(player);
        when(place.getLevel()).thenReturn(level);
        when(place.getItemInHand()).thenReturn(stack);
        when(place.getClickedPos()).thenReturn(device);
        when(place.getClickedFace()).thenReturn(Direction.UP);
        when(place.getHand()).thenReturn(hand);
        when(place.canPlace()).thenReturn(true);
        when(player.level()).thenReturn(level);
        when(player.getItemInHand(hand)).thenReturn(stack);
        when(player.isAlive()).thenReturn(true);
        when(player.mayBuild()).thenReturn(true);
        when(player.getEyePosition()).thenReturn(device.getCenter());
        when(player.isWithinBlockInteractionRange(device, 1)).thenReturn(true);
        when(player.mayInteract(level, device)).thenReturn(true);
        when(level.dimension()).thenReturn(Level.OVERWORLD);
        when(level.enabledFeatures()).thenReturn(FeatureFlags.DEFAULT_FLAGS);
        var server = mock(MinecraftServer.class, RETURNS_DEEP_STUBS);
        when(level.getServer()).thenReturn(server);
        when(server.reloadableRegistries().lookup()).thenReturn(PlatformBootstrap.registries());
        when(level.getRandom()).thenReturn(RandomSource.create(1));
        when(level.hasChunkAt(device)).thenReturn(true);
        when(level.isUnobstructed(any(), eq(device), any())).thenReturn(true);
        when(level.setBlock(eq(device), any(), anyInt())).thenReturn(true);
        var state = item.getBlock().defaultBlockState();
        when(level.getBlockState(device)).thenReturn(state);
        var block = makeDevice(lyrics);
        when(level.getBlockEntity(device)).thenReturn(block);
        var projector = (ProjectorPlacement) block;
        var ctx = mock(IPayloadContext.class);
        when(ctx.player()).thenReturn(player);
        var frame = new ProjectionFrame(4, 6, -12, 90, 9, 4);
        var request = new ProjectorPlacementPacket(Level.OVERWORLD.identifier(), device, lyrics, frame, 31);
        assertEquals(request, PacketCodecFixture.roundTrip(ProjectorPlacementPacket.STREAM_CODEC, request));
        var success = new ProjectorPlacementResult(31, true);
        assertEquals(success, PacketCodecFixture.roundTrip(ProjectorPlacementResult.STREAM_CODEC, success));
        try (var network = mockStatic(PacketDistributor.class)) {
            assertFalse(item.place(place).consumesAction());
            assertEquals(4, stack.getCount());
            ProjectorPlacementPacket.handle(request, ctx);
            assertTrue(item.place(place).consumesAction());
            assertEquals(3, stack.getCount());
            assertEquals(0, projector.getFrameAspect());
            ProjectorPlacementPacket.tick(null);
            assertEquals(2.25f, projector.getFrameAspect());
            network.verify(() -> PacketDistributor.sendToPlayer(player, success));
            assertFalse(item.place(place).consumesAction());

            var replacement = makeDevice(lyrics);
            when(level.getBlockEntity(device)).thenReturn(replacement);
            var retry = new ProjectorPlacementPacket(Level.OVERWORLD.identifier(), device, lyrics, frame, 32);
            ProjectorPlacementPacket.handle(retry, ctx);
            assertTrue(item.place(place).consumesAction());
            when(level.getBlockEntity(device)).thenReturn(null);
            ProjectorPlacementPacket.tick(null);
            assertEquals(0, ((ProjectorPlacement) replacement).getFrameAspect());
            network.verify(() -> PacketDistributor.sendToPlayer(player, new ProjectorPlacementResult(32, false)));

            when(level.getBlockEntity(device)).thenReturn(replacement);
            when(player.isShiftKeyDown()).thenReturn(true);
            assertTrue(item.place(place).consumesAction());
            assertEquals(1, stack.getCount());
            assertEquals(0, ((ProjectorPlacement) replacement).getFrameAspect());
            when(player.isShiftKeyDown()).thenReturn(false);
            var denied = new ProjectorPlacementPacket(Level.OVERWORLD.identifier(), device, lyrics, frame, 33);
            ProjectorPlacementPacket.handle(denied, ctx);
            when(player.mayInteract(level, device)).thenReturn(false);
            assertFalse(item.place(place).consumesAction());
            network.verify(() -> PacketDistributor.sendToPlayer(player, new ProjectorPlacementResult(33, false)));
            when(player.mayInteract(level, device)).thenReturn(true);
            var expires = new ProjectorPlacementPacket(Level.OVERWORLD.identifier(), device, lyrics, frame, 34);
            ProjectorPlacementPacket.handle(expires, ctx);
            player.tickCount += 21;
            ProjectorPlacementPacket.tick(null);
            assertFalse(item.place(place).consumesAction());
            assertEquals(1, stack.getCount());
            network.verify(() -> PacketDistributor.sendToPlayer(player, new ProjectorPlacementResult(34, false)));
        } finally {
            ProjectorPlacementPacket.shutdown(null);
        }
    }

    @Test
    void screenIndexLoadsOldWorldsAndRoundTripsMultipleProjectors() {
        var index = AudioPlaybackIndexSavedData.CODEC.parse(NbtOps.INSTANCE, new CompoundTag()).getOrThrow();
        assertFalse(index.hasVideoProjectorFor(device));
        index.setVideoProjectorSource(device.east(), device);
        index.setVideoProjectorSource(device.above(), device);
        var saved = AudioPlaybackIndexSavedData.CODEC.encodeStart(NbtOps.INSTANCE, index).getOrThrow();
        var restored = AudioPlaybackIndexSavedData.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
        restored.setVideoProjectorSource(device.east(), device.west());
        assertTrue(restored.hasVideoProjectorFor(device));
        assertTrue(restored.hasVideoProjectorFor(device.west()));
        restored.setVideoProjectorSource(device.above(), null);
        assertFalse(restored.hasVideoProjectorFor(device));
    }

    private BlockEntity makeDevice(boolean lyrics) {
        return lyrics ? new LyricProjectorBlockEntity(device, ModBlocks.LYRIC_PROJECTOR.get().defaultBlockState())
                : new VideoProjectorBlockEntity(device, ModBlocks.VIDEO_PROJECTOR.get().defaultBlockState());
    }

    private static void load(BlockEntity entity, CompoundTag tag) {
        var reporter = new ProblemReporter.Collector();
        entity.loadCustomOnly(TagValueInput.create(reporter, PlatformBootstrap.registries(), tag));
        assertTrue(reporter.isEmpty());
    }
}
