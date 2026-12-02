package com.zhongbai233.net_music_can_play_bili.network;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import com.zhongbai233.net_music_can_play_bili.link.AudioPlaybackIndexSavedData.EndpointEntry;
import com.zhongbai233.net_music_can_play_bili.media.audio.SeatCalibration;
import com.zhongbai233.net_music_can_play_bili.media.sync.PlaybackSourceId;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SeatCalibrationWireTest {
    @Test void requestsAndPreviewGoThroughRealPayloadCodecs() {
        var id = UUID.randomUUID();
        var r = new SpeakerCalibrationRequest(id, Identifier.withDefaultNamespace("overworld"), BlockPos.ZERO,
                "auditorium", SpeakerCalibrationRequest.Action.APPLY_TIME);
        assertEquals(r, PacketCodecFixture.roundTrip(SpeakerCalibrationRequest.STREAM_CODEC, r));
        var o = new SeatCalibration.Output(55L, 1, -1, 2.5f, .25f, .33f, SeatCalibration.Condition.OK, 0x81ff070c, 2500, 34986);
        var view = new SpeakerCalibrationStatus(id, SpeakerCalibrationStatus.Stage.REVIEW, new Vec3(6, 7.62, 9), true, List.of(o));
        assertEquals(view, PacketCodecFixture.roundTrip(SpeakerCalibrationStatus.STREAM_CODEC, view));
    }

    @Test void oldSavesDefaultToUnityAndRemoteSpeakersReceiveTheSavedTrim() {
        var id = UUID.randomUUID();
        var e = new EndpointEntry(UUID.randomUUID(), id.toString(), 10, 25, 4, .9f, true, 64, 19, -3.5f, 0x87f37f85, 34986);
        JsonObject json = EndpointEntry.CODEC.encodeStart(JsonOps.INSTANCE, e).getOrThrow().getAsJsonObject();
        assertEquals(e, EndpointEntry.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        json.addProperty("emissionDirection", 0xf37f85);
        assertEquals(0xf37f85, EndpointEntry.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow().emissionDirection());
        json.remove("emissionDirection");
        assertEquals(0, EndpointEntry.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow().emissionDirection());
        json.remove("seatDelayMicros");
        assertEquals(0, EndpointEntry.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow().seatDelayMicros());
        json.remove("seatTrimDb");
        assertEquals(0, EndpointEntry.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow().calibrationDb());
        var packet = AudioEndpointSnapshotPacket.from(PlaybackSourceId.of(id), BlockPos.of(10), List.of(e));
        var decoded = PacketCodecFixture.roundTrip(AudioEndpointSnapshotPacket.STREAM_CODEC, packet);
        assertEquals(0x87f37f85, decoded.endpoints().getFirst().emissionDirection());
        assertEquals(34986, decoded.endpoints().getFirst().seatDelayMicros());
        assertEquals(-3.5f, decoded.endpoints().getFirst().calibrationDb());
        assertEquals(.9f, decoded.endpoints().getFirst().volume());
        assertEquals(64f, decoded.endpoints().getFirst().maxDistance());
    }
}
