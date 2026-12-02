package com.zhongbai233.net_music_can_play_bili.client;

import com.zhongbai233.net_music_can_play_bili.blockentity.VideoProjectorBlockEntity;
import com.zhongbai233.net_music_can_play_bili.blockentity.ModernTurntableBlockEntity;
import com.zhongbai233.net_music_can_play_bili.gui.VideoProjectorScreen;
import com.zhongbai233.net_music_can_play_bili.init.ModItems;
import com.zhongbai233.net_music_can_play_bili.network.ProjectorFramePacket;
import com.zhongbai233.net_music_can_play_bili.network.ProjectorPlacementPacket;
import com.zhongbai233.net_music_can_play_bili.network.ProjectorPlacementResult;
import com.zhongbai233.net_music_can_play_bili.testsupport.DeviceAdapterBootstrap;
import java.util.Optional;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 从工具使用事件到两角提交、取消回页的完整输入链，客户端世界和网络用替身。 */
class ProjectorSelectionInputTest {
    @BeforeAll
    static void bootstrap() {
        DeviceAdapterBootstrap.initialize();
    }

    @Test
    void separatePressesLockAndCommitWhileHoldingUseNeverPlacesOrSavesTwice() throws ReflectiveOperationException {
        var mc = mock(Minecraft.class);
        mc.player = mock(LocalPlayer.class);
        mc.level = mock(ClientLevel.class);
        var connection = mock(ClientPacketListener.class);
        when(mc.getConnection()).thenReturn(connection);
        var options = mock(Options.class);
        var optionField = Minecraft.class.getField("options");
        optionField.setAccessible(true);
        optionField.set(mc, options);
        var use = mock(KeyMapping.class);
        var useField = Options.class.getField("keyUse");
        useField.setAccessible(true);
        useField.set(options, use);
        var pos = new BlockPos(0, 80, 4);
        var device = mock(VideoProjectorBlockEntity.class);
        when(device.getBlockPos()).thenReturn(pos);
        when(mc.level.getBlockEntity(pos)).thenReturn(device);
        when(mc.player.isAlive()).thenReturn(true);
        when(mc.player.mayBuild()).thenReturn(true);
        when(mc.player.getMainHandItem()).thenReturn(new ItemStack(ModItems.MEDIA_MANAGEMENT_TOOL.get()));
        mc.hitResult = new BlockHitResult(pos.getCenter(), Direction.SOUTH, pos, false);
        when(mc.player.getEyePosition()).thenReturn(new Vec3(3, 83, 5));
        when(mc.player.getLookAngle()).thenReturn(new Vec3(0, 0, -1));
        var wall = new BlockHitResult(new Vec3(0.1, 81.1, 0), Direction.SOUTH, new BlockPos(0, 81, -1), false);
        when(mc.level.clip(any())).thenReturn(wall);
        try (var singleton = mockStatic(Minecraft.class)) {
            singleton.when(Minecraft::getInstance).thenReturn(mc);
            when(mc.player.isShiftKeyDown()).thenReturn(true);
            assertFalse(click(use).isCanceled());
            when(mc.player.isShiftKeyDown()).thenReturn(false);
            assertTrue(click(use).isCanceled());
            when(use.isDown()).thenReturn(true);
            ProjectorFrameSelection.onTick(null);
            assertTrue(click(use).isCanceled());
            verify(connection, times(1)).send(any(CustomPacketPayload.class));
            when(use.isDown()).thenReturn(false);
            ProjectorFrameSelection.onTick(null);
            assertTrue(click(use).isCanceled());
            assertTrue(click(use).isCanceled());
            verify(connection, times(1)).send(any(CustomPacketPayload.class));
            ProjectorFrameSelection.onTick(null);
            assertTrue(click(use).isCanceled());
            assertTrue(click(use).isCanceled());
            var packets = ArgumentCaptor.forClass(CustomPacketPayload.class);
            verify(connection, times(2)).send(packets.capture());
            var finish = (ProjectorFramePacket) packets.getAllValues().getLast();
            assertFalse(finish.cancel());
            assertEquals(3, finish.frame().orElseThrow().width());
            assertEquals(2, finish.frame().orElseThrow().screenHeight());
            ProjectorFrameSelection.onTick(null);
            ProjectorFrameSelection.begin(pos);
            assertTrue(click(use).isCanceled());
            var escape = new ScreenEvent.Opening(null, mock(PauseScreen.class));
            ProjectorFrameSelection.onOpening(escape);
            assertInstanceOf(VideoProjectorScreen.class, escape.getNewScreen());
            verify(connection).send(new ProjectorFramePacket(pos, true, Optional.empty()));
        } finally {
            ProjectorFrameSelection.onLogout(null);
        }
    }

    private static InputEvent.InteractionKeyMappingTriggered click(KeyMapping key) {
        return click(key, InteractionHand.MAIN_HAND);
    }

    private static InputEvent.InteractionKeyMappingTriggered click(KeyMapping key, InteractionHand hand) {
        var event = new InputEvent.InteractionKeyMappingTriggered(1, key, hand);
        ProjectorFrameSelection.onInteraction(event);
        return event;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void selectsTwoWorldCornersBeforeAnyPlacementAndRetriesOnlyTheMountingSpot(boolean offHand) throws Exception {
        var mc = mock(Minecraft.class);
        var level = mc.level = mock(ClientLevel.class);
        var player = mc.player = mock(LocalPlayer.class);
        var connection = mock(ClientPacketListener.class);
        when(mc.getConnection()).thenReturn(connection);
        when(level.dimension()).thenReturn(Level.OVERWORLD);
        when(player.level()).thenReturn(level);
        when(player.mayBuild()).thenReturn(true);
        when(player.isAlive()).thenReturn(true);
        var hand = offHand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        var stack = new ItemStack(offHand ? ModItems.LYRIC_PROJECTOR.get() : ModItems.VIDEO_PROJECTOR.get());
        when(player.getItemInHand(hand)).thenReturn(stack);
        when(player.getMainHandItem()).thenReturn(offHand ? ItemStack.EMPTY : stack);
        when(player.getOffhandItem()).thenReturn(offHand ? stack : ItemStack.EMPTY);
        var options = mock(Options.class);
        var optionsField = Minecraft.class.getField("options");
        optionsField.setAccessible(true);
        optionsField.set(mc, options);
        var use = mock(KeyMapping.class);
        var keyField = Options.class.getField("keyUse");
        keyField.setAccessible(true);
        keyField.set(options, use);
        var wall = new BlockHitResult(new Vec3(.1, 81.1, 0), Direction.SOUTH, new BlockPos(0, 81, -1), false);
        mc.hitResult = wall;
        when(level.clip(any())).thenReturn(wall);
        when(player.getEyePosition()).thenReturn(new Vec3(3, 83, 5));
        when(player.getLookAngle()).thenReturn(new Vec3(0, 0, -1));
        var floor = new BlockPos(4, 79, 7);
        when(level.getBlockState(any())).thenReturn(Blocks.AIR.defaultBlockState());
        when(level.getBlockState(floor)).thenReturn(Blocks.STONE.defaultBlockState());
        when(level.getBlockState(floor.east())).thenReturn(Blocks.STONE.defaultBlockState());
        try (var singleton = mockStatic(Minecraft.class)) {
            singleton.when(Minecraft::getInstance).thenReturn(mc);
            when(player.isShiftKeyDown()).thenReturn(true);
            assertFalse(click(use, hand).isCanceled());
            when(player.isShiftKeyDown()).thenReturn(false);
            when(level.getBlockEntity(wall.getBlockPos())).thenReturn(mock(ModernTurntableBlockEntity.class));
            assertFalse(click(use, hand).isCanceled());
            when(level.getBlockEntity(wall.getBlockPos())).thenReturn(null);
            assertTrue(click(use, hand).isCanceled());
            ProjectorFrameSelection.onTick(null);
            assertTrue(click(use, hand).isCanceled());
            assertTrue(click(use, hand).isCanceled());
            verify(connection, never()).send(any(CustomPacketPayload.class));
            ProjectorFrameSelection.onTick(null);
            mc.hitResult = new BlockHitResult(floor.getCenter(), Direction.UP, floor, false);
            assertFalse(click(use, hand).isCanceled());
            assertTrue(click(use, hand).isCanceled());
            var packets = ArgumentCaptor.forClass(CustomPacketPayload.class);
            verify(connection).send(packets.capture());
            var first = assertInstanceOf(ProjectorPlacementPacket.class, packets.getValue());
            assertEquals(floor.above(), first.pos());
            assertEquals(offHand, first.offHand());
            assertEquals(3, first.frame().width());
            assertEquals(2, first.frame().screenHeight());
            ProjectorFrameSelection.placementResult(new ProjectorPlacementResult(first.requestId(), false));
            ProjectorFrameSelection.onTick(null);
            mc.hitResult = new BlockHitResult(floor.east().getCenter(), Direction.UP, floor.east(), false);
            assertFalse(click(use, hand).isCanceled());
            verify(connection, times(2)).send(packets.capture());
            var retry = (ProjectorPlacementPacket) packets.getValue();
            assertEquals(floor.above().east(), retry.pos());
            assertEquals(first.frame().offsetX() - 1, retry.frame().offsetX());
            ProjectorFrameSelection.placementResult(new ProjectorPlacementResult(retry.requestId(), true));
            ProjectorFrameSelection.onTick(null);
            assertTrue(click(use, hand).isCanceled());
            ProjectorFrameSelection.onTick(null);
            when(player.isShiftKeyDown()).thenReturn(true);
            assertFalse(click(use, hand).isCanceled());
        } finally {
            ProjectorFrameSelection.onLogout(null);
        }
    }
}
