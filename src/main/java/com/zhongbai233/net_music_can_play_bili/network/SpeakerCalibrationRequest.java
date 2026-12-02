package com.zhongbai233.net_music_can_play_bili.network;

import com.zhongbai233.net_music_can_play_bili.server.SpeakerCalibrationService;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** 玩家只发送操作意图，实际座位、音箱名单和可写入的分贝值均由服务端决定。 */
public record SpeakerCalibrationRequest(UUID token, Identifier dimension, BlockPos source, String preset, Action action)
        implements CustomPacketPayload {
    /** BEGIN 开始选座，MEASURE 固定耳位，APPLY 保存电平与朝向，APPLY_TIME 同时对齐到达时间，
     * RESET 清除电平和延时，CANCEL 结束本次临时测量。 */
    public enum Action { BEGIN, MEASURE, APPLY, RESET, CANCEL, APPLY_TIME }
    public static final Type<SpeakerCalibrationRequest> TYPE = new Type<>(NetworkPayloadIds.id("speaker_calibrate"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SpeakerCalibrationRequest> STREAM_CODEC =
            StreamCodec.of((buf, v) -> {
                buf.writeUUID(v.token);
                Identifier.STREAM_CODEC.encode(buf, v.dimension);
                buf.writeBlockPos(v.source);
                buf.writeUtf(v.preset, 32);
                buf.writeEnum(v.action);
            }, buf -> new SpeakerCalibrationRequest(buf.readUUID(), Identifier.STREAM_CODEC.decode(buf),
                    buf.readBlockPos(), buf.readUtf(32), buf.readEnum(Action.class)));
    @Override public Type<SpeakerCalibrationRequest> type() { return TYPE; }
    public static void handle(SpeakerCalibrationRequest request, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) SpeakerCalibrationService.handle(player, request);
    }
}
