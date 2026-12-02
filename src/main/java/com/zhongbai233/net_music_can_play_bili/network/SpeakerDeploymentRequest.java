package com.zhongbai233.net_music_can_play_bili.network;

import com.zhongbai233.net_music_can_play_bili.server.SpeakerDeploymentService;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** 在音源旁选择预设，空标识结束当前音源的引导。方块放置由服务端游戏事件确认。 */
public record SpeakerDeploymentRequest(Identifier dimension, BlockPos source, String preset, int requestId)
        implements CustomPacketPayload {
    public static final Type<SpeakerDeploymentRequest> TYPE = new Type<>(NetworkPayloadIds.id("speaker_deploy"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SpeakerDeploymentRequest> STREAM_CODEC =
            StreamCodec.composite(Identifier.STREAM_CODEC, SpeakerDeploymentRequest::dimension, BlockPos.STREAM_CODEC,
                    SpeakerDeploymentRequest::source, ByteBufCodecs.stringUtf8(32), SpeakerDeploymentRequest::preset,
                    ByteBufCodecs.VAR_INT, SpeakerDeploymentRequest::requestId, SpeakerDeploymentRequest::new);

    @Override
    public Type<SpeakerDeploymentRequest> type() {
        return TYPE;
    }

    /** 服务端验证玩家和音源后启动或结束个人引导。 */
    public static void handle(SpeakerDeploymentRequest request, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && request.requestId() > 0
                && player.level().dimension().identifier().equals(request.dimension()))
            SpeakerDeploymentService.select(player, request.source(), request.preset(), request.requestId());
    }
}
