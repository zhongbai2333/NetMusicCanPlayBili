package com.zhongbai233.net_music_can_play_bili.gui;

import com.zhongbai233.net_music_can_play_bili.link.SpeakerPreset;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerDeploymentChoice;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerDeploymentRequest;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerDeploymentStatus;
import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import java.util.HashSet;
import net.minecraft.client.InputType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import org.joml.Matrix3x2fStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 从配置页、侧栏和原生完成按钮验证玩家的完整放置与补位流程。 */
class SpeakerDeploymentHudTest {
    private final BlockPos pos = new BlockPos(8, 63, 11);
    private final Minecraft mc = mock(Minecraft.class);
    private final Font font = mock(Font.class);
    private final ClientPacketListener connection = mock(ClientPacketListener.class);
    private final GuiGraphicsExtractor graphics = mock(GuiGraphicsExtractor.class);
    private final RenderGuiEvent.Post hud = mock(RenderGuiEvent.Post.class);
    private long now = 9000;
    private MockedStatic<Minecraft> client;
    private MockedStatic<Util> clock;

    @BeforeAll
    static void bootstrap() {
        PlatformBootstrap.initialize();
    }

    @BeforeEach
    void setUp() throws Exception {
        var fontField = Minecraft.class.getField("font");
        fontField.setAccessible(true);
        fontField.set(mc, font);
        var optionsField = Minecraft.class.getField("options");
        optionsField.setAccessible(true);
        optionsField.set(mc, mock(Options.class));
        mc.level = mock(ClientLevel.class);
        mc.player = mock(LocalPlayer.class);
        when(mc.player.isAlive()).thenReturn(true);
        when(mc.level.dimension()).thenReturn(Level.OVERWORLD);
        when(mc.getLastInputType()).thenReturn(InputType.MOUSE);
        when(mc.getConnection()).thenReturn(connection);
        when(graphics.guiWidth()).thenReturn(360);
        when(graphics.guiHeight()).thenReturn(240);
        when(graphics.pose()).thenReturn(new Matrix3x2fStack(16));
        when(hud.getGuiGraphics()).thenReturn(graphics);
        client = mockStatic(Minecraft.class);
        clock = mockStatic(Util.class, CALLS_REAL_METHODS);
        client.when(Minecraft::getInstance).thenReturn(mc);
        clock.when(Util::getMillis).thenAnswer(call -> now);
        doAnswer(call -> {
            mc.screen = call.getArgument(0);
            if (mc.screen instanceof SpeakerDeploymentCompleteScreen complete) {
                complete.width = 360;
                complete.height = 240;
                complete.init();
            }
            return null;
        }).when(mc).setScreen(nullable(Screen.class));
    }

    @AfterEach
    void clean() {
        SpeakerDeploymentHud.logout(null);
        clock.close();
        client.close();
    }

    private void update(String preset, int mask, int requestId, boolean awaitingChoice) {
        SpeakerDeploymentHud.accept(new SpeakerDeploymentStatus(
                Level.OVERWORLD.identifier(), pos, preset, mask, false, requestId, awaitingChoice));
    }

    private void advance() {
        now += 500;
        SpeakerDeploymentHud.tick(null);
    }

    private BlackGoldButton button(Screen screen, String label) {
        return screen.children().stream().filter(BlackGoldButton.class::isInstance).map(BlackGoldButton.class::cast)
                .filter(b -> b.getMessage().equals(SpeakerDeploymentHud.text(label))).findFirst().orElseThrow();
    }

    private SpeakerDeploymentChoice submittedChoice() {
        var sent = ArgumentCaptor.forClass(SpeakerDeploymentChoice.class);
        verify(connection).send(sent.capture());
        var choice = sent.getValue();
        assertEquals(pos, choice.source());
        assertEquals("cinema", choice.preset());
        assertEquals(Level.OVERWORLD.identifier(), choice.dimension());
        assertTrue(choice.requestId() > 0);
        return choice;
    }

    @Test
    void presetStartsInWorldAndKeepRemembersTheChoiceAcrossRepairs() {
        var setup = new SpeakerPresetScreen(mock(Screen.class), pos);
        mc.screen = setup;
        setup.width = 360;
        setup.height = 240;
        setup.init();
        button(setup, "start").onPress(null);
        var outgoing = ArgumentCaptor.forClass(SpeakerDeploymentRequest.class);
        verify(connection).send(outgoing.capture());
        var request = outgoing.getValue();
        assertEquals("cinema", request.preset());
        assertTrue(request.requestId() > 0);
        update("cinema", 9, 0, false);
        assertSame(setup, mc.screen);
        update("cinema", 9, request.requestId(), false);
        assertNull(mc.screen);
        advance();
        SpeakerDeploymentHud.render(hud);
        verify(font).split(eq(SpeakerDeploymentHud.text("hint.R")), anyInt());

        update("cinema", 15, 0, true);
        SpeakerDeploymentHud.tick(null);
        assertNull(mc.screen);
        var inventory = mock(Screen.class);
        mc.screen = inventory;
        advance();
        assertSame(inventory, mc.screen);
        mc.screen = null;
        advance();
        var complete = assertInstanceOf(SpeakerDeploymentCompleteScreen.class, mc.screen);
        assertTrue(complete.isInGameUi());
        assertFalse(complete.isPauseScreen());
        assertEquals(2, complete.children().size());
        complete.extractRenderState(graphics, 0, 0, 0);
        verify(graphics).centeredText(eq(font), eq(SpeakerDeploymentHud.text("complete_cinema", 3)), eq(180), anyInt(), anyInt());
        button(complete, "keep").onPress(null);
        var choice = submittedChoice();
        assertTrue(choice.keep());
        update("cinema", 15, 0, true);
        advance();
        assertSame(complete, mc.screen);
        update("cinema", 15, choice.requestId(), false);
        advance();
        assertNull(mc.screen);
        assertEquals(SpeakerPreset.CINEMA, SpeakerDeploymentHud.current(pos));
        clearInvocations(graphics, font);
        update("cinema", 13, 0, false);
        SpeakerDeploymentHud.render(hud);
        verify(font).split(eq(SpeakerDeploymentHud.text("hint.R")), anyInt());
        update("cinema", 15, 0, false);
        advance();
        assertNull(mc.screen);
    }

    @Test
    void endWaitsForConfirmationThenReleasesThePersonalGuide() {
        update("cinema", 15, 0, true);
        mc.options.hideGui = true;
        advance();
        assertNull(mc.screen);
        mc.options.hideGui = false;
        advance();
        var complete = assertInstanceOf(SpeakerDeploymentCompleteScreen.class, mc.screen);
        var keepButton = button(complete, "keep");
        button(complete, "stop").onPress(null);
        assertFalse(keepButton.active);
        complete.onClose();
        var choice = submittedChoice();
        assertFalse(choice.keep());
        update("", 0, choice.requestId(), false);
        advance();
        assertNull(mc.screen);
        assertNull(SpeakerDeploymentHud.current(pos));
    }

    @Test
    void escapeChoosesKeepAndABrokenSpeakerWithdrawsTheCompletionScreen() {
        update("cinema", 15, 0, true);
        advance();
        var complete = assertInstanceOf(SpeakerDeploymentCompleteScreen.class, mc.screen);
        complete.onClose();
        assertTrue(submittedChoice().keep());
        update("cinema", 13, 0, false);
        SpeakerDeploymentHud.tick(null);
        assertNull(mc.screen);
        SpeakerDeploymentHud.render(hud);
        verify(font).split(eq(SpeakerDeploymentHud.text("hint.R")), anyInt());
        update("cinema", 15, 0, true);
        advance();
        assertInstanceOf(SpeakerDeploymentCompleteScreen.class, mc.screen);
    }

    @ParameterizedTest
    @EnumSource(SpeakerPreset.class)
    void wireframeShowsThePresetThenPlacementProgressAndFinallyAllAssignedSpeakers(SpeakerPreset preset) {
        update(preset.id, 0, 0, false);
        var setup = new SpeakerPresetScreen(mock(Screen.class), pos);
        setup.width = 360;
        setup.height = 240;
        setup.init();
        setup.extractRenderState(graphics, 0, 0, 0);
        var landmark = preset == SpeakerPreset.PARK ? SpeakerDeploymentHud.text("full_mix")
                : Component.translatable("gui.net_music_can_play_bili.speaker.screen");
        verify(graphics).centeredText(eq(font), eq(landmark), anyInt(), anyInt(), anyInt());

        update(preset.id, 1 | preset.screenBit(), 0, false);
        advance();
        clearInvocations(graphics);
        SpeakerDeploymentHud.render(hud);
        verify(graphics).centeredText(eq(font), eq(SpeakerDeploymentHud.text("progress", preset.hasScreen ? 2 : 1, preset.size() + (preset.hasScreen ? 1 : 0))),
                anyInt(), anyInt(), anyInt());
        // 已放的第一台和正在引导的第二台各有一个闭合边框。
        verify(graphics, times(2)).outline(anyInt(), anyInt(), anyInt(), anyInt(), anyInt());

        update(preset.id, preset.fullMask(), 0, true);
        advance();
        var complete = assertInstanceOf(SpeakerDeploymentCompleteScreen.class, mc.screen);
        clearInvocations(graphics);
        complete.extractRenderState(graphics, 0, 0, 0);
        verify(graphics).centeredText(eq(font), eq(landmark), anyInt(), anyInt(), anyInt());
        verify(graphics, times(preset.size())).outline(anyInt(), anyInt(), anyInt(), anyInt(), anyInt());
        verify(mc, never()).getAtlasManager();
    }

    @Test
    void auditoriumShowsTwentyFourDistinctPositionsAndGuidesOnlyTheScreenWhenAllSpeakersSurvive() {
        var preset = SpeakerPreset.AUDITORIUM;
        var scene = SpeakerDeploymentHud.SCENE;
        var seats = new HashSet<Vec3>();
        for (int i = 0; i < preset.size(); i++) assertTrue(seats.add(scene.seat(preset, i)));
        for (int i = 4; i < preset.size(); i += 2) {
            var left = scene.seat(preset, i);
            var right = scene.seat(preset, i + 1);
            assertEquals(-left.x, right.x);
            assertEquals(left.z, right.z);
        }
        update(preset.id, preset.fullMask() ^ preset.screenBit(), 0, false);
        advance();
        SpeakerDeploymentHud.render(hud);
        verify(font).split(eq(SpeakerDeploymentHud.text("hint.screen")), anyInt());
        verify(graphics).centeredText(eq(font), eq(SpeakerDeploymentHud.text("progress", 24, 25)), anyInt(), anyInt(), anyInt());
        assertNull(mc.screen);
    }
}
