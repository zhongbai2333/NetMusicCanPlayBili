package com.zhongbai233.net_music_can_play_bili.network;

import com.zhongbai233.net_music_can_play_bili.gui.SpeakerDeploymentHud;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** 服务端确认的部署快照。位图表示就绪声位，空预设关闭引导，awaitingChoice 表示本次部署还有待确认的完成页。 */
public record SpeakerDeploymentStatus(Identifier dimension, BlockPos source, String preset, int mask, boolean rejected,
        int requestId, boolean awaitingChoice) implements CustomPacketPayload {
    public static final Type<SpeakerDeploymentStatus> TYPE = new Type<>(NetworkPayloadIds.id("speaker_deploy_status"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SpeakerDeploymentStatus> STREAM_CODEC =
            StreamCodec.composite(Identifier.STREAM_CODEC, SpeakerDeploymentStatus::dimension, BlockPos.STREAM_CODEC,
                    SpeakerDeploymentStatus::source, ByteBufCodecs.stringUtf8(32), SpeakerDeploymentStatus::preset,
                    ByteBufCodecs.VAR_INT, SpeakerDeploymentStatus::mask, ByteBufCodecs.BOOL,
                    SpeakerDeploymentStatus::rejected, ByteBufCodecs.VAR_INT, SpeakerDeploymentStatus::requestId,
                    ByteBufCodecs.BOOL, SpeakerDeploymentStatus::awaitingChoice, SpeakerDeploymentStatus::new);

    @Override
    public Type<SpeakerDeploymentStatus> type() {
        return TYPE;
    }

    /** 仅客户端处理，网络快照是清单与 HUD 的唯一进度来源。 */
    public static void handle(SpeakerDeploymentStatus status, IPayloadContext context) {
        context.enqueueWork(() -> SpeakerDeploymentHud.accept(status));
    }
}
