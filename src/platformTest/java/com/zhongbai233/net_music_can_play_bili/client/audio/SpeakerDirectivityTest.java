package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.bili.SpeakerAudioRelay;
import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.media.audio.SpeakerDirectivity;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SpeakerDirectivityTest {
    @Test void rotationIsIndependentOfChannelExceptForTheSubwoofer() {
        var relay = new SpeakerAudioRelay();
        var id = UUID.randomUUID();
        var north = SpeakerDirectivity.pack(new Vector3f(0, 0, -1));
        assertSame(Vec3.ZERO, relay.emissionAxis());
        relay.setEmissionDirection(id, 2, north);
        relay.setEmissionDirection(id, 1, 0);
        relay.setEmissionDirection(id, 2, 0);
        for (int channel : List.of(SpeakerBlockEntity.CH_C, SpeakerBlockEntity.CH_FULL_MIX, SpeakerBlockEntity.CH_LTR)) {
            relay.setChannelIndex(channel);
            var pattern = relay.emissionPattern();
            assertEquals(1, pattern.highGain(0, 0, -7));
            assertEquals(.63536, pattern.highGain(2, 0, 0), .00001);
            assertEquals(.37544, pattern.highGain(0, 2, 0), .00001);
            assertEquals(.2704, pattern.highGain(0, 0, 20), .00001);
            assertEquals(1, pattern.highGain(0, 0, 0));
        }
        relay.setChannelIndex(SpeakerBlockEntity.CH_LFE);
        assertEquals(1, relay.emissionPattern().highGain(0, 0, 20));
        relay.setChannelIndex(SpeakerBlockEntity.CH_L);
        assertEquals(-1, relay.emissionAxis().z);
        relay.setEmissionDirection(UUID.randomUUID(), 0, 0);
        assertSame(Vec3.ZERO, relay.emissionAxis());
    }

    @Test void ceilingBeamCanTurnWhilePointingStraightDownEvenWithALegacySnapshot() {
        var down = new Vector3f(0, -1, 0);
        var a = SpeakerDirectivity.pack(down, new Vector3f(1, 0, 0));
        var b = SpeakerDirectivity.pack(down, new Vector3f(0, 0, 1));
        var relay = new SpeakerAudioRelay();
        var id = UUID.randomUUID();
        relay.setEmissionDirection(id, 1, a);
        var broad = relay.emissionPattern().highGain(1, -1, 0);
        var narrow = relay.emissionPattern().highGain(0, -1, 1);
        assertTrue(broad > narrow * 1.25);
        relay.setEmissionDirection(id, 2, b);
        relay.setEmissionDirection(id, 2, SpeakerDirectivity.pack(down));
        assertEquals(narrow, relay.emissionPattern().highGain(1, -1, 0), .0001);
        assertEquals(broad, relay.emissionPattern().highGain(0, -1, -1), .0001);
    }

    @Test void eachIndirectPathUsesItsFirstLegEvenWhenArrivingFromBehind() {
        Vec3 axis = new Vec3(0, 0, -1), front = axis.scale(2), back = axis.scale(-3);
        var pattern = SpeakerDirectivity.fromFront(axis);
        var first = new SpeakerReflectionContact(front, Direction.SOUTH, "stone", .8f, .7f);
        var single = new SpeakerReflection(Vec3.ZERO, back, back, Direction.NORTH, "stone", .02, .6f, .4f);
        var twice = new SpeakerReflection(Vec3.ZERO, back, back, Direction.NORTH, "stone", .03, .5f, .3f, first);
        assertEquals(.4f * .2704f, single.emittedAlong(pattern).highGain(), .00001);
        assertSame(twice, twice.emittedAlong(pattern));
        var around = SpeakerDiffraction.from(List.of(Vec3.ZERO, front, new Vec3(1, 0, 1), back));
        assertSame(around, around.emittedAlong(pattern));
        var reversed = around.emittedAlong(SpeakerDirectivity.fromFront(axis.reverse()));
        assertEquals(around.lowGain(), reversed.lowGain());
        assertEquals(around.delaySeconds(), reversed.delaySeconds());
        assertEquals(around.highGain() * .2704f, reversed.highGain(), .00001);
        var obstructed = new SpeakerTransmission(.1f, .2f);
        assertTrue(reversed.combinedWith(obstructed).highGain() < around.combinedWith(obstructed).highGain());
    }
}
