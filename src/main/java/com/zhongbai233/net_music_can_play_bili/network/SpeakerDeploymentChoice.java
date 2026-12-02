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

/** 完成页上对个人指导的选择。keep 为真时保留后续补位提醒，为假时结束跟踪。 */
public record SpeakerDeploymentChoice(Identifier dimension, BlockPos source, String preset, boolean keep, int requestId)
        implements CustomPacketPayload {
    /** 完成页请求的网络标识。 */
    public static final Type<SpeakerDeploymentChoice> TYPE = new Type<>(NetworkPayloadIds.id("speaker_deploy_choice"));
    /** 玩家只回传当前布置的标识和选择，完成情况由服务端核实。 */
    public static final StreamCodec<RegistryFriendlyByteBuf, SpeakerDeploymentChoice> STREAM_CODEC =
            StreamCodec.composite(Identifier.STREAM_CODEC, SpeakerDeploymentChoice::dimension,
                    BlockPos.STREAM_CODEC, SpeakerDeploymentChoice::source,
                    ByteBufCodecs.stringUtf8(32), SpeakerDeploymentChoice::preset,
                    ByteBufCodecs.BOOL, SpeakerDeploymentChoice::keep,
                    ByteBufCodecs.VAR_INT, SpeakerDeploymentChoice::requestId, SpeakerDeploymentChoice::new);

    @Override
    public Type<SpeakerDeploymentChoice> type() {
        return TYPE;
    }

    /** 最后一台音响可以离音源很远，服务端按该玩家正在维护的预设核对选择。 */
    public static void handle(SpeakerDeploymentChoice choice, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && choice.requestId() > 0
                && player.level().dimension().identifier().equals(choice.dimension())) {
            SpeakerDeploymentService.choose(player, choice.source(), choice.preset(), choice.keep(), choice.requestId());
        }
    }
}
