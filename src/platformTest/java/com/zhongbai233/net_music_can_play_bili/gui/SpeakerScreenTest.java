package com.zhongbai233.net_music_can_play_bili.gui;

import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerConfigPacket;
import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import net.minecraft.client.InputType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 通过配置页的按钮切换声位、试听和保存，检查现有存档的分配及每次试听的生命周期。 */
class SpeakerScreenTest {
    @Test
    void switchingPagesKeepsTheDraftAndAuditionsStopOnReplayReassignmentAndClose() {
        PlatformBootstrap.initialize();
        var client = mock(Minecraft.class);
        var audio = mock(SoundManager.class);
        var connection = mock(ClientPacketListener.class);
        var speaker = mock(SpeakerBlockEntity.class);
        var pos = new BlockPos(-18, 73, 45);
        client.level = mock(ClientLevel.class);
        when(client.level.getBlockEntity(pos)).thenReturn(speaker);
        when(client.getSoundManager()).thenReturn(audio);
        when(client.getConnection()).thenReturn(connection);
        when(client.getLastInputType()).thenReturn(InputType.MOUSE);
        when(speaker.getChannelIndex()).thenReturn(SpeakerBlockEntity.CH_RTR);
        when(speaker.getVolume()).thenReturn(1F);
        try (var access = mockStatic(Minecraft.class)) {
            access.when(Minecraft::getInstance).thenReturn(client);
            var screen = new SpeakerScreen(pos);
            screen.width = 400;
            screen.height = 240;
            screen.buildWidgets();
            assertTrue(button(screen, "fusion_off").active);
            press(screen, "advanced");
            assertTrue(button(screen, "ceiling").visible);
            press(screen, "basic");
            screen.onSave();
            verifyNoInteractions(connection);

            press(screen, "test");
            var first = ArgumentCaptor.forClass(SoundInstance.class);
            verify(audio).play(first.capture());
            assertTrue(first.getValue().getX() > 0 && first.getValue().getY() > 0 && first.getValue().getZ() > 0);
            press(screen, "test");
            verify(audio).stop(first.getValue());
            var played = ArgumentCaptor.forClass(SoundInstance.class);
            verify(audio, times(2)).play(played.capture());
            press(screen, "fusion_off");
            press(screen, "mono");
            verify(audio).stop(played.getValue());
            press(screen, "test");
            var last = ArgumentCaptor.forClass(SoundInstance.class);
            verify(audio, times(3)).play(last.capture());
            assertEquals(0, last.getValue().getX());
            screen.onClose();
            verify(connection).send(new SpeakerConfigPacket(pos, SpeakerBlockEntity.CH_FULL_MIX, 1, true));
            screen.removed();
            verify(audio).stop(last.getValue());
        }
    }

    private static BlackGoldButton button(SpeakerScreen screen, String key) {
        var message = Component.translatable("gui.net_music_can_play_bili.speaker." + key);
        return screen.children().stream().filter(BlackGoldButton.class::isInstance).map(BlackGoldButton.class::cast)
                .filter(button -> button.getMessage().equals(message)).findFirst().orElseThrow();
    }

    private static void press(SpeakerScreen screen, String key) {
        var button = button(screen, key);
        assertTrue(button.active && button.visible);
        button.onPress(null);
    }
}
