package com.zhongbai233.net_music_can_play_bili.server;

import com.zhongbai233.net_music_can_play_bili.block.SpeakerBlock;
import com.zhongbai233.net_music_can_play_bili.block.VideoProjectorBlock;
import com.zhongbai233.net_music_can_play_bili.blockentity.VideoProjectorBlockEntity;
import com.zhongbai233.net_music_can_play_bili.blockentity.LiveStreamerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import com.zhongbai233.net_music_can_play_bili.init.ModBlocks;
import com.zhongbai233.net_music_can_play_bili.link.AudioLinkIndex;
import com.zhongbai233.net_music_can_play_bili.link.AudioPlaybackIndexSavedData;
import com.zhongbai233.net_music_can_play_bili.link.SpeakerPreset;
import com.zhongbai233.net_music_can_play_bili.media.sync.PlaybackSourceId;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerDeploymentChoice;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerCalibrationRequest;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerCalibrationStatus;
import net.neoforged.fml.ModList;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerDeploymentRequest;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerDeploymentStatus;
import com.zhongbai233.net_music_can_play_bili.testsupport.DeviceAdapterBootstrap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 从配置包、正常放置、拆除及音响设置入口验证服务器发给 HUD 的真实位图。 */
class SpeakerDeploymentServiceTest {
    private final BlockPos source = new BlockPos(7, 70, -3);
    private final ServerLevel level = mock(ServerLevel.class);
    private final Map<BlockPos, BlockEntity> blocks = new HashMap<>();
    private final List<ServerPlayer> players = new ArrayList<>();
    private final Map<ServerPlayer, SpeakerDeploymentStatus> latest = new HashMap<>();
    private final AudioPlaybackIndexSavedData index = new AudioPlaybackIndexSavedData();
    private final ServerTickEvent.Post tick = mock(ServerTickEvent.Post.class);
    private MockedStatic<AudioPlaybackIndexSavedData> indexes;
    private MockedStatic<PacketDistributor> network;
    private ServerPlayer player;

    @BeforeAll
    static void bootstrap() {
        DeviceAdapterBootstrap.initialize();
    }

    @BeforeEach
    void setUp() {
        indexes = mockStatic(AudioPlaybackIndexSavedData.class);
        indexes.when(() -> AudioPlaybackIndexSavedData.get(level)).thenReturn(index);
        network = mockStatic(PacketDistributor.class);
        network.when(() -> PacketDistributor.sendToPlayer(any(), any(SpeakerDeploymentStatus.class)))
                .thenAnswer(call -> {
                    latest.put(call.getArgument(0), call.getArgument(1));
                    return null;
                });
        var server = mock(MinecraftServer.class);
        var list = mock(PlayerList.class);
        when(tick.getServer()).thenReturn(server);
        when(server.getPlayerList()).thenReturn(list);
        when(list.getPlayers()).thenReturn(players);
        when(level.dimension()).thenReturn(Level.OVERWORLD);
        when(level.hasChunkAt(any())).thenReturn(true);
        when(level.getBlockEntity(any())).thenAnswer(call -> blocks.get(call.getArgument(0)));
        player = addPlayer();
        var streamer = mock(LiveStreamerBlockEntity.class);
        when(streamer.getPlaybackSourceId()).thenReturn(PlaybackSourceId.of(UUID.randomUUID()));
        blocks.put(source, streamer);
    }

    @AfterEach
    void clean() {
        SpeakerCalibrationService.shutdown();
        SpeakerDeploymentService.shutdown(null);
        AudioLinkIndex.clear();
        network.close();
        indexes.close();
    }

    private ServerPlayer addPlayer() {
        var actor = mock(ServerPlayer.class);
        when(actor.level()).thenReturn(level);
        when(actor.position()).thenReturn(source.getCenter());
        when(actor.getEyePosition()).thenAnswer(call -> actor.position().add(0, 1.62, 0));
        when(actor.isAlive()).thenReturn(true);
        when(actor.mayBuild()).thenReturn(true);
        when(actor.mayInteract(eq(level), any())).thenReturn(true);
        when(actor.getPersistentData()).thenReturn(new CompoundTag());
        players.add(actor);
        return actor;
    }

    private void select(ServerPlayer actor, String preset) {
        var ctx = mock(IPayloadContext.class);
        when(ctx.player()).thenReturn(actor);
        SpeakerDeploymentRequest.handle(
                new SpeakerDeploymentRequest(Level.OVERWORLD.identifier(), source, preset, 19), ctx);
    }

    private void choose(ServerPlayer actor, String preset, boolean keep) {
        var ctx = mock(IPayloadContext.class);
        when(ctx.player()).thenReturn(actor);
        SpeakerDeploymentChoice.handle(
                new SpeakerDeploymentChoice(Level.OVERWORLD.identifier(), source, preset, keep, 70), ctx);
    }

    private SpeakerBlockEntity place(ServerPlayer actor, int offset) {
        var block = (SpeakerBlock) ModBlocks.SPEAKER.get();
        BlockPos pos = source.offset(offset, 1, 8);
        var speaker = new SpeakerBlockEntity(pos, block.defaultBlockState());
        speaker.setLevel(level);
        blocks.put(pos, speaker);
        block.setPlacedBy(level, pos, speaker.getBlockState(), actor, ItemStack.EMPTY);
        return speaker;
    }

    private void remove(SpeakerBlockEntity speaker) {
        speaker.preRemoveSideEffects(speaker.getBlockPos(), speaker.getBlockState());
        blocks.remove(speaker.getBlockPos());
    }

    private VideoProjectorBlockEntity placeScreen(int offset) {
        var block = (VideoProjectorBlock) ModBlocks.VIDEO_PROJECTOR.get();
        BlockPos pos = source.offset(offset, 2, 5);
        var video = new VideoProjectorBlockEntity(pos, block.defaultBlockState());
        video.setLevel(level);
        blocks.put(pos, video);
        block.setPlacedBy(level, pos, video.getBlockState(), player, ItemStack.EMPTY);
        return video;
    }

    @Test
    void cinemaCountsExistingScreensAcrossUnloadAndOnlyLosesTheScreenWhenTheLastOneIsGone() {
        var preexisting = placeScreen(1);
        preexisting.linkTo(source);
        select(player, "cinema");
        for (int i = 0; i < 3; i++) place(player, i);
        tick();
        assertEquals(SpeakerPreset.CINEMA.fullMask(), latest.get(player).mask());
        assertTrue(latest.get(player).awaitingChoice());
        choose(player, "cinema", true);
        preexisting.setRemoved();
        blocks.remove(preexisting.getBlockPos());
        SpeakerDeploymentService.logout(new PlayerEvent.PlayerLoggedOutEvent(player));
        SpeakerDeploymentService.login(new PlayerEvent.PlayerLoggedInEvent(player));
        assertEquals(15, latest.get(player).mask());
        var other = placeScreen(2);
        other.linkTo(source);
        preexisting.preRemoveSideEffects(preexisting.getBlockPos(), preexisting.getBlockState());
        tick();
        assertEquals(15, latest.get(player).mask());
        other.unlink();
        tick();
        assertEquals(7, latest.get(player).mask());
        var rolledBack = placeScreen(4);
        blocks.remove(rolledBack.getBlockPos());
        var foreign = placeScreen(5);
        foreign.linkTo(source.above(6));
        tick();
        assertEquals(7, latest.get(player).mask());
        var replacement = placeScreen(6);
        tick();
        assertEquals(source, replacement.getLinkedTurntablePos());
        assertEquals(15, latest.get(player).mask());
        assertFalse(latest.get(player).awaitingChoice());
    }

    @Test
    void auditoriumAssignsAllTwentyFourSpeakersAndRepairsJustOneArraySlot() {
        var preset = SpeakerPreset.AUDITORIUM;
        select(player, preset.id);
        var screen = placeScreen(1);
        var speakers = new ArrayList<SpeakerBlockEntity>();
        for (int i = 0; i < 24; i++) speakers.add(place(player, i));
        tick();
        assertEquals(source, screen.getLinkedTurntablePos());
        assertEquals(0x1ffffff, latest.get(player).mask());
        for (int i = 0; i < speakers.size(); i++) assertEquals(preset.channel(i), speakers.get(i).getChannelIndex());
        remove(speakers.get(10));
        tick();
        assertEquals(preset.fullMask() ^ (1 << 10), latest.get(player).mask());
        var replacement = place(player, 30);
        tick();
        assertEquals(preset.channel(10), replacement.getChannelIndex());
        assertTrue(latest.get(player).awaitingChoice());
    }

    private void tick() {
        SpeakerDeploymentService.tick(tick);
    }

    @Test
    void aDeployedTheaterOnlyTurnsToTheMeasuredSeatWhenThePlayerSaves() {
        var preset = SpeakerPreset.SURROUND;
        var media = (LiveStreamerBlockEntity) blocks.get(source);
        index.upsertSource(source, media.getPlaybackSourceId(), AudioPlaybackIndexSavedData.SourceKind.LIVE_STREAMER);
        placeScreen(1).linkTo(source);
        select(player, preset.id);
        var speakers = new ArrayList<SpeakerBlockEntity>();
        for (int i = 0; i < preset.size(); i++) speakers.add(place(player, i));
        tick();
        var seat = source.getCenter().add(1.25, 2, -2);
        doReturn(seat).when(player).getEyePosition();
        var clearRoom = mock(ChunkAccess.class);
        when(level.getChunk(anyInt(), anyInt(), eq(ChunkStatus.FULL), eq(false))).thenReturn(clearRoom);
        when(clearRoom.getBlockState(any())).thenReturn(Blocks.AIR.defaultBlockState());
        var before = speakers.stream().map(SpeakerBlockEntity::getAim).toList();
        var token = UUID.randomUUID();
        var reports = new ArrayList<SpeakerCalibrationStatus>();
        network.when(() -> PacketDistributor.sendToPlayer(eq(player), any(SpeakerCalibrationStatus.class)))
                .thenAnswer(call -> { reports.add(call.getArgument(1)); return null; });
        java.util.function.Consumer<SpeakerCalibrationRequest.Action> request = action -> SpeakerCalibrationService.handle(player,
                new SpeakerCalibrationRequest(token, Level.OVERWORLD.identifier(), source, preset.id, action));
        try (var mods = mockStatic(ModList.class)) {
            mods.when(ModList::get).thenReturn(mock(ModList.class));
            for (var action : List.of(SpeakerCalibrationRequest.Action.CANCEL, SpeakerCalibrationRequest.Action.APPLY)) {
                request.accept(SpeakerCalibrationRequest.Action.BEGIN);
                assertEquals(SpeakerCalibrationStatus.Stage.WALK, reports.getLast().stage());
                request.accept(SpeakerCalibrationRequest.Action.MEASURE);
                for (int i = 0; i < 3; i++) SpeakerCalibrationService.tick(tick);
                var review = reports.getLast();
                assertEquals(SpeakerCalibrationStatus.Stage.REVIEW, review.stage());
                assertEquals(seat, review.seat());
                assertTrue(review.canApply(), review.outputs()::toString);
                assertEquals(11, review.outputs().stream().filter(o -> o.proposedDirection() != 0).count());
                assertEquals(before, speakers.stream().map(SpeakerBlockEntity::getAim).toList());
                request.accept(action);
                for (int i = 0; i < 3; i++) SpeakerCalibrationService.tick(tick);
            }
        }
        assertEquals(SpeakerCalibrationStatus.Stage.SAVED, reports.getLast().stage());
        for (int i = 0; i < speakers.size(); i++) {
            var speaker = speakers.get(i);
            if (speaker.getChannelIndex() == SpeakerBlockEntity.CH_LFE) assertEquals(before.get(i), speaker.getAim());
            else assertTrue(speaker.aimFor(seat.subtract(net.minecraft.world.phys.Vec3.atLowerCornerOf(speaker.getBlockPos())))
                    .equals(speaker.getAim()));
        }
    }

    @Test
    void repairEarlierHolesAfterCompletionAndSkipSurvivingSpeakers() {
        select(player, "cinema");
        var left = place(player, 12);
        var right = place(player, -5);
        var sub = place(player, 2);
        tick();
        assertEquals(7, latest.get(player).mask());
        assertEquals(source, sub.getLinkedTurntablePos());
        assertEquals(SpeakerBlockEntity.CH_L, left.getChannelIndex());
        assertEquals(SpeakerBlockEntity.CH_R, right.getChannelIndex());
        assertEquals(SpeakerBlockEntity.CH_LFE, sub.getChannelIndex());
        var extra = place(player, 4);
        tick();
        assertFalse(extra.isLinked());
        remove(right);
        tick();
        assertEquals(5, latest.get(player).mask());
        var replacement = place(player, -5);
        tick();
        assertEquals(7, latest.get(player).mask());
        assertEquals(SpeakerBlockEntity.CH_R, replacement.getChannelIndex());
        remove(sub);
        remove(left);
        tick();
        assertEquals(2, latest.get(player).mask());
        assertEquals(0, SpeakerPreset.CINEMA.next(2));
        var first = place(player, 7);
        var last = place(player, 9);
        tick();
        assertEquals(SpeakerBlockEntity.CH_L, first.getChannelIndex());
        assertEquals(SpeakerBlockEntity.CH_LFE, last.getChannelIndex());
        assertEquals(7, latest.get(player).mask());
    }

    @Test
    void existingEndpointsReassignmentUnlinkAndForeignSource() {
        var preexisting = place(player, 1);
        preexisting.configureForDeployment(source, SpeakerBlockEntity.CH_R);
        select(player, "cinema");
        assertEquals(2, latest.get(player).mask());
        preexisting.setChannelIndex(SpeakerBlockEntity.CH_LFE);
        tick();
        assertEquals(4, latest.get(player).mask());
        preexisting.unlink();
        tick();
        assertEquals(0, latest.get(player).mask());
        var foreign = place(player, 4);
        foreign.linkTo(source.above(4));
        tick();
        assertEquals(source.above(4), foreign.getLinkedTurntablePos());
        assertEquals(0, latest.get(player).mask());
        select(player, "");
        var normal = place(player, 7);
        tick();
        assertFalse(normal.isLinked());
        assertEquals("", latest.get(player).preset());
    }

    @Test
    void sharedSourceUsesCommittedPlacementsOnlyAndNeverDoubleAssigns() {
        var second = addPlayer();
        select(player, "stereo");
        select(second, "stereo");
        var reverted = place(player, 3);
        blocks.remove(reverted.getBlockPos());
        var left = place(second, 3);
        var right = place(player, 8);
        tick();
        assertFalse(reverted.isLinked());
        assertEquals(SpeakerBlockEntity.CH_L, left.getChannelIndex());
        assertEquals(SpeakerBlockEntity.CH_R, right.getChannelIndex());
        assertEquals(3, latest.get(second).mask());
        remove(left);
        tick();
        assertEquals(2, latest.get(player).mask());
        assertEquals(2, latest.get(second).mask());
    }

    @Test
    void keepAndEndArePersonalPersistedChoicesEvenFarFromTheSource() {
        var other = addPlayer();
        select(player, "stereo");
        select(other, "stereo");
        var first = place(player, 12);
        var second = place(other, 18);
        tick();
        assertTrue(latest.get(player).awaitingChoice());
        assertTrue(latest.get(other).awaitingChoice());
        SpeakerDeploymentService.logout(new PlayerEvent.PlayerLoggedOutEvent(player));
        SpeakerDeploymentService.login(new PlayerEvent.PlayerLoggedInEvent(player));
        assertTrue(latest.get(player).awaitingChoice());

        when(player.position()).thenReturn(source.offset(60, 0, 0).getCenter());
        when(other.position()).thenReturn(source.offset(-60, 0, 0).getCenter());
        choose(player, "stereo", true);
        choose(other, "stereo", false);
        assertFalse(latest.get(player).awaitingChoice());
        assertEquals(3, latest.get(player).mask());
        assertEquals("", latest.get(other).preset());
        assertEquals(source, first.getLinkedTurntablePos());
        assertEquals(SpeakerBlockEntity.CH_R, second.getChannelIndex());

        for (var actor : players) {
            SpeakerDeploymentService.logout(new PlayerEvent.PlayerLoggedOutEvent(actor));
            SpeakerDeploymentService.login(new PlayerEvent.PlayerLoggedInEvent(actor));
        }
        assertFalse(latest.get(player).awaitingChoice());
        remove(first);
        var unmanaged = place(other, 23);
        tick();
        assertFalse(unmanaged.isLinked());
        assertEquals(2, latest.get(player).mask());
        place(player, 32);
        tick();
        assertEquals(3, latest.get(player).mask());
        assertFalse(latest.get(player).awaitingChoice());
        assertEquals("", latest.get(other).preset());
    }

    @Test
    void staleCompletionActionsRecheckCurrentSlotsBeforeChangingTheGuide() {
        select(player, "stereo");
        place(player, 3);
        var right = place(player, 4);
        tick();
        choose(player, "park", false);
        assertTrue(latest.get(player).awaitingChoice());
        remove(right);
        choose(player, "stereo", false);
        assertEquals("stereo", latest.get(player).preset());
        assertEquals(1, latest.get(player).mask());
        assertFalse(latest.get(player).awaitingChoice());
        place(player, 5);
        tick();
        assertTrue(latest.get(player).awaitingChoice());
        choose(player, "stereo", true);
        choose(player, "stereo", false);
        assertEquals("stereo", latest.get(player).preset());
        assertFalse(latest.get(player).awaitingChoice());
        select(player, "cinema");
        place(player, 6);
        tick();
        assertEquals("cinema", latest.get(player).preset());
        assertFalse(latest.get(player).awaitingChoice());
        placeScreen(1);
        tick();
        assertTrue(latest.get(player).awaitingChoice());
    }

    @Test
    void repeatedMonoRolesKeepTheirIdentityThroughUnloadLogoutAndRepair() {
        select(player, "park");
        var first = place(player, 1);
        var second = place(player, 2);
        var third = place(player, 3);
        var fourth = place(player, 4);
        tick();
        assertEquals(15, latest.get(player).mask());
        third.setRemoved();
        blocks.remove(third.getBlockPos());
        tick();
        assertEquals(15, latest.get(player).mask());
        SpeakerDeploymentService.logout(new PlayerEvent.PlayerLoggedOutEvent(player));
        remove(second);
        SpeakerDeploymentService.login(new PlayerEvent.PlayerLoggedInEvent(player));
        assertEquals(13, latest.get(player).mask());
        var repair = place(player, 9);
        tick();
        assertEquals(15, latest.get(player).mask());
        assertEquals(SpeakerBlockEntity.CH_FULL_MIX, repair.getChannelIndex());
        remove(fourth);
        remove(first);
        tick();
        assertEquals(6, latest.get(player).mask());
    }

    @Test
    void deniedStartupAndReplacedSourceCannotConfigureBlocks() {
        when(player.mayBuild()).thenReturn(false);
        select(player, "cinema");
        assertTrue(latest.get(player).rejected());
        when(player.mayBuild()).thenReturn(true);
        select(player, "cinema");
        var queued = place(player, 2);
        AudioLinkIndex.removePlaybackSource(level, source);
        var replacement = mock(LiveStreamerBlockEntity.class);
        when(replacement.getPlaybackSourceId()).thenReturn(PlaybackSourceId.of(UUID.randomUUID()));
        blocks.put(source, replacement);
        AudioLinkIndex.ensurePlaybackSourceAt(level, source);
        tick();
        assertFalse(queued.isLinked());
        assertEquals("", latest.get(player).preset());
    }

    @Test
    void heightChannelsSurviveEarlierGaps() {
        select(player, "surround");
        var speakers = new ArrayList<SpeakerBlockEntity>();
        for (int i = 0; i < SpeakerPreset.SURROUND.size(); i++) speakers.add(place(player, 20 - i));
        tick();
        assertEquals(4095, latest.get(player).mask());
        for (int i = 0; i < speakers.size(); i++)
            assertEquals(SpeakerPreset.SURROUND.channel(i), speakers.get(i).getChannelIndex());
        remove(speakers.get(2));
        remove(speakers.get(11));
        tick();
        assertEquals(2043, latest.get(player).mask());
        var right = place(player, -10);
        var ceiling = place(player, -9);
        tick();
        assertEquals(SpeakerBlockEntity.CH_R, right.getChannelIndex());
        assertEquals(SpeakerBlockEntity.CH_RTR, ceiling.getChannelIndex());
        assertEquals(4095, latest.get(player).mask());
        assertEquals(0, latest.get(player).requestId());
    }

    @Test
    void switchingDimensionsPausesAssignmentsAndReturnsToTheSameGuide() {
        select(player, "cinema");
        var other = mock(ServerLevel.class);
        when(other.dimension()).thenReturn(Level.NETHER);
        when(player.level()).thenReturn(other);
        var ctx = mock(IPayloadContext.class);
        when(ctx.player()).thenReturn(player);
        SpeakerDeploymentRequest.handle(
                new SpeakerDeploymentRequest(Level.OVERWORLD.identifier(), source, "park", 42), ctx);
        var extra = place(player, 4);
        tick();
        assertFalse(extra.isLinked());
        when(player.level()).thenReturn(level);
        var frontLeft = place(player, 3);
        tick();
        assertEquals(SpeakerBlockEntity.CH_L, frontLeft.getChannelIndex());
        assertEquals("cinema", latest.get(player).preset());
    }
}
