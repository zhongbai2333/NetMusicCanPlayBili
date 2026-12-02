package com.zhongbai233.net_music_can_play_bili.network;

import com.zhongbai233.net_music_can_play_bili.gui.SpeakerCalibrationScreen;
import com.zhongbai233.net_music_can_play_bili.media.audio.SeatCalibration;
import com.zhongbai233.net_music_can_play_bili.media.audio.SeatCalibration.Output;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** 固定参考座的测量结果。客户端可切换试听，各台音箱在确认前保留原设置。 */
public record SpeakerCalibrationStatus(UUID token, Stage stage, Vec3 seat, boolean canApply, List<Output> outputs)
        implements CustomPacketPayload {
    public enum Stage { WALK, REVIEW, SAVED, RESET, INCOMPLETE, CHANGED, UNAVAILABLE, EXPIRED }
    public SpeakerCalibrationStatus {
        outputs = List.copyOf(outputs);
        if (outputs.size() > SeatCalibration.MAX_SPEAKERS) throw new IllegalArgumentException("speaker count");
    }
    public SpeakerCalibrationStatus(UUID token, Stage stage) { this(token, stage, Vec3.ZERO, false, List.of()); }
    public static final Type<SpeakerCalibrationStatus> TYPE = new Type<>(NetworkPayloadIds.id("speaker_calibration_status"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SpeakerCalibrationStatus> STREAM_CODEC =
            StreamCodec.of((buf, v) -> {
                buf.writeUUID(v.token);
                buf.writeEnum(v.stage);
                Vec3.STREAM_CODEC.encode(buf, v.seat);
                buf.writeBoolean(v.canApply);
                buf.writeCollection(v.outputs, (b, o) -> {
                    b.writeLong(o.pos());
                    b.writeByte(o.channel());
                    b.writeFloat(o.savedDb());
                    b.writeFloat(o.proposedDb());
                    b.writeFloat(o.originalLevel());
                    b.writeFloat(o.calibratedLevel());
                    b.writeEnum(o.condition());
                    b.writeInt(o.proposedDirection());
                    b.writeVarInt(o.savedDelayMicros());
                    b.writeVarInt(o.proposedDelayMicros());
                });
            }, buf -> new SpeakerCalibrationStatus(buf.readUUID(), buf.readEnum(Stage.class), Vec3.STREAM_CODEC.decode(buf),
                    buf.readBoolean(), buf.readCollection(net.minecraft.network.FriendlyByteBuf.limitValue(
                            java.util.ArrayList::new, SeatCalibration.MAX_SPEAKERS), b -> {
                        long pos = b.readLong();
                        int channel = b.readUnsignedByte();
                        if (channel >= SeatCalibration.CHANNELS) throw new IllegalArgumentException("speaker channel");
                        return new Output(pos, channel, b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(),
                                b.readEnum(SeatCalibration.Condition.class), b.readInt(),
                                SeatCalibration.clampDelay(b.readVarInt()), SeatCalibration.clampDelay(b.readVarInt()));
                    })));
    @Override public Type<SpeakerCalibrationStatus> type() { return TYPE; }
    public static void handle(SpeakerCalibrationStatus status, IPayloadContext context) {
        SpeakerCalibrationScreen.accept(status);
    }
}
