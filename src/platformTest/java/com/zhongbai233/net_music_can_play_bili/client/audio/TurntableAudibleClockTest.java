package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.bili.SpeakerAudioRelay;
import com.zhongbai233.net_music_can_play_bili.bili.StereoOpenALHandler;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class TurntableAudibleClockTest {
    @Test
    void readsOnlyTheMasterUntilItsClockIsUnavailableThenUsesTheLatestAudibleSpeaker() {
        var deck = new BlockPos(50, 40, 30);
        var main = mock(StereoOpenALHandler.class);
        var left = mock(SpeakerAudioRelay.class);
        var right = mock(SpeakerAudioRelay.class);
        try {
            ClientAudioOutputRegistry.registerStereo(main, deck, 2f);
            ClientAudioOutputRegistry.registerRelay(deck.west(), deck, left);
            ClientAudioOutputRegistry.registerRelay(deck.east(), deck, right);
            when(main.getPositionMillis()).thenReturn(150L, -1L);
            when(main.getOutputDelayMillis()).thenReturn(10L);
            when(left.getPositionMillis()).thenReturn(400L);
            when(left.getOutputDelayMillis()).thenReturn(50L);
            when(right.getPositionMillis()).thenReturn(450L);
            when(right.getOutputDelayMillis()).thenReturn(120L);

            assertEquals(2140L, ClientAudioOutputRegistry.getAudibleMillis(deck));
            verify(left, never()).getPositionMillis();
            verify(right, never()).getPositionMillis();
            assertEquals(2350L, ClientAudioOutputRegistry.getAudibleMillis(deck));
        } finally {
            ClientAudioOutputRegistry.clearMachineOverrideForSpeaker(deck.west());
            ClientAudioOutputRegistry.clearMachineOverrideForSpeaker(deck.east());
            ClientAudioOutputRegistry.unregisterStereo(main);
        }
    }
}
