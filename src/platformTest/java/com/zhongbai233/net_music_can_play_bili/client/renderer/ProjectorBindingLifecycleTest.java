package com.zhongbai233.net_music_can_play_bili.client.renderer;

import com.github.tartaricacid.netmusic.api.lyric.LyricRecord;
import com.zhongbai233.net_music_can_play_bili.blockentity.*;
import com.zhongbai233.net_music_can_play_bili.client.ModernTurntableVideoClient;
import com.zhongbai233.net_music_can_play_bili.client.renderer.video.VideoBillboardPreview;
import com.zhongbai233.net_music_can_play_bili.init.ModBlocks;
import com.zhongbai233.net_music_can_play_bili.media.sync.PlaybackSync;
import com.zhongbai233.net_music_can_play_bili.link.AudioPlaybackIndexSavedData;
import com.zhongbai233.net_music_can_play_bili.link.ClientLinkRegistry;
import com.zhongbai233.net_music_can_play_bili.testsupport.DeviceAdapterBootstrap;
import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import it.unimi.dsi.fastutil.ints.Int2ObjectAVLTreeMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProjectorBindingLifecycleTest {
    private static final BlockPos PROJECTOR = new BlockPos(15, 80, 4);
    private static final BlockPos SOURCE = new BlockPos(19, 80, 4);

    @BeforeAll static void registerDevices() { DeviceAdapterBootstrap.initialize(); }
    @AfterEach void unregister() { ClientLinkRegistry.unlink(PROJECTOR); }

    private SyncedBlockEntity projector(boolean lyrics) {
        return lyrics ? new LyricProjectorBlockEntity(PROJECTOR, ModBlocks.LYRIC_PROJECTOR.get().defaultBlockState())
                      : new VideoProjectorBlockEntity(PROJECTOR, ModBlocks.VIDEO_PROJECTOR.get().defaultBlockState());
    }

    private SyncedBlockEntity loadSavedProjector(boolean lyrics, Level level) {
        var original = projector(lyrics);
        if (original instanceof LyricProjectorBlockEntity lyric) lyric.linkTo(SOURCE);
        else ((VideoProjectorBlockEntity) original).linkTo(SOURCE);
        var copy = projector(lyrics);
        var registries = PlatformBootstrap.registries();
        copy.loadCustomOnly(TagValueInput.create(ProblemReporter.DISCARDING, registries,
                original.getUpdateTag(registries)));
        copy.setLevel(level);
        copy.onLoad();
        return copy;
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void rendererResumesWhenSourceReturnsAndHonoursUnlinkPacket(boolean lyrics) {
        var level = mock(ClientLevel.class);
        when(level.isClientSide()).thenReturn(true);
        var client = mock(Minecraft.class);
        client.level = level;
        try (var game = mockStatic(Minecraft.class)) {
            game.when(Minecraft::getInstance).thenReturn(client);
            var device = loadSavedProjector(lyrics, level);
            when(level.getBlockState(PROJECTOR)).thenReturn(device.getBlockState());
            assertTrue(ClientLinkRegistry.getSources(SOURCE).contains(PROJECTOR));
            var context = mock(BlockEntityRendererProvider.Context.class);
            var videoRenderer = new VideoProjectorRenderer(context);
            var lyricRenderer = new LyricProjectorRenderer(context);
            var videoState = videoRenderer.createRenderState();
            var lyricState = lyricRenderer.createRenderState();
            Runnable render = () -> {
                if (device instanceof LyricProjectorBlockEntity lyric)
                    lyricRenderer.extractRenderState(lyric, lyricState, 0, Vec3.ZERO, null);
                else videoRenderer.extractRenderState((VideoProjectorBlockEntity) device, videoState, 0, Vec3.ZERO, null);
            };
            render.run();
            verify(level, never()).getBlockEntity(SOURCE);
            when(level.hasChunkAt(SOURCE)).thenReturn(true);
            render.run(); // Chunk present, block entity has not arrived yet.
            assertEquals(SOURCE, ((ProjectorSourceBinding) device).getLinkedTurntablePos());
            assertEquals(lyrics, ClientLinkRegistry.isSubtitleProjectionTarget(SOURCE));
            assertFalse(lyrics ? lyricState.visible : videoState.visible);

            if (lyrics) {
                var source = spy(PlatformBootstrap.turntable(SOURCE));
                when(source.isPlaying()).thenReturn(true);
                var record = mock(LyricRecord.class);
                var lines = new Int2ObjectAVLTreeMap<String>();
                lines.put(0, "恢复的歌词");
                when(record.getLyrics()).thenReturn(lines);
                when(source.getClientLyricRecord()).thenReturn(record);
                when(level.getBlockEntity(SOURCE)).thenReturn(source);
            } else {
                var source = mock(LiveStreamerBlockEntity.class);
                when(source.isPlaying()).thenReturn(true);
                when(level.getBlockEntity(SOURCE)).thenReturn(source);
            }
            render.run();
            assertTrue(lyrics ? lyricState.visible : videoState.visible);
            if (lyrics) assertEquals("恢复的歌词", lyricState.currentLine.getString());
            when(level.hasChunkAt(SOURCE)).thenReturn(false);
            render.run();
            assertEquals(SOURCE, ((ProjectorSourceBinding) device).getLinkedTurntablePos());

            device.loadCustomOnly(TagValueInput.create(ProblemReporter.DISCARDING, PlatformBootstrap.registries(),
                    new CompoundTag()));
            render.run();
            assertNull(((ProjectorSourceBinding) device).getLinkedTurntablePos());
            assertFalse(ClientLinkRegistry.isTargetLinked(SOURCE));
            assertFalse(lyrics ? lyricState.visible : videoState.visible);
        }
    }

    @Test
    void videoProjectorLoadedAfterPlayingTurntableRequestsItsCurrentSession() {
        var level = mock(ClientLevel.class);
        when(level.isClientSide()).thenReturn(true);
        var source = spy(PlatformBootstrap.turntable(SOURCE));
        doReturn(true).when(source).isPlaying();
        doReturn(new PlaybackSync.Metadata("film", 630, 2400)).when(source).getPlaybackSyncMetadata();
        when(level.hasChunkAt(SOURCE)).thenReturn(true);
        when(level.getBlockEntity(SOURCE)).thenReturn(source);
        var client = mock(Minecraft.class);
        client.level = level;
        try (var game = mockStatic(Minecraft.class); var video = mockStatic(ModernTurntableVideoClient.class)) {
            game.when(Minecraft::getInstance).thenReturn(client);
            var device = (VideoProjectorBlockEntity) loadSavedProjector(false, level);
            when(level.getBlockState(PROJECTOR)).thenReturn(device.getBlockState());
            var renderer = new VideoProjectorRenderer(mock(BlockEntityRendererProvider.Context.class));
            var state = renderer.createRenderState();
            renderer.extractRenderState(device, state, 0, Vec3.ZERO, null);
            assertTrue(state.visible);
            assertEquals("film", state.sessionId());
            video.verify(() -> ModernTurntableVideoClient.syncFromTurntableForProjectorIfPossible(source, device));
            assertTrue(VideoBillboardPreview.isProjectorRenderedByBer(PROJECTOR));
            device.setRemoved();
            assertFalse(VideoBillboardPreview.isProjectorRenderedByBer(PROJECTOR));
            assertFalse(ClientLinkRegistry.isTargetLinked(SOURCE));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void scheduledServerTickKeepsUnloadedSourcesAndClearsReplacedOnes(boolean lyrics) {
        var level = mock(ServerLevel.class);
        when(level.dimension()).thenReturn(Level.OVERWORLD);
        var saved = new AudioPlaybackIndexSavedData();
        try (var index = mockStatic(AudioPlaybackIndexSavedData.class)) {
            index.when(() -> AudioPlaybackIndexSavedData.get(level))
                    .thenReturn(saved);
            var device = loadSavedProjector(lyrics, level);
            var binding = (ProjectorSourceBinding) device;
            when(level.getBlockEntity(PROJECTOR)).thenReturn(device);
            var state = device.getBlockState();
            verify(level).scheduleTick(PROJECTOR, state.getBlock(), 40);
            Runnable tick = () -> state.tick(level, PROJECTOR, RandomSource.create(1));
            tick.run();
            verify(level, never()).getBlockState(SOURCE);
            assertEquals(SOURCE, binding.getLinkedTurntablePos());

            when(level.hasChunkAt(SOURCE)).thenReturn(true);
            when(level.getBlockState(SOURCE)).thenReturn(ModBlocks.MODERN_TURNTABLE.get().defaultBlockState());
            tick.run();
            verify(level, never()).getBlockEntity(SOURCE);
            assertEquals(SOURCE, binding.getLinkedTurntablePos());
            assertEquals(!lyrics, binding.acceptsSource(ModBlocks.LIVE_STREAMER.get().defaultBlockState()));

            when(level.getBlockState(SOURCE)).thenReturn(Blocks.AIR.defaultBlockState());
            tick.run();
            assertNull(binding.getLinkedTurntablePos());
            verify(level).sendBlockUpdated(PROJECTOR, state, state, 3);
            verify(level, times(3)).scheduleTick(PROJECTOR, state.getBlock(), 40);
            tick.run();
            verify(level, times(3)).scheduleTick(PROJECTOR, state.getBlock(), 40);
        }
    }
}
