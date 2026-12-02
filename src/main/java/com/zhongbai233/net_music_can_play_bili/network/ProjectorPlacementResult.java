package com.zhongbai233.net_music_can_play_bili.network;

import com.zhongbai233.net_music_can_play_bili.client.ProjectorFrameSelection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** 原版放置事务的结果。失败时保留两角，只需重选投影仪安装点。 */
public record ProjectorPlacementResult(int requestId, boolean placed) implements CustomPacketPayload {
    public static final Type<ProjectorPlacementResult> TYPE = new Type<>(NetworkPayloadIds.id("projector_place_result"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ProjectorPlacementResult> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, ProjectorPlacementResult::requestId, ByteBufCodecs.BOOL, ProjectorPlacementResult::placed,
            ProjectorPlacementResult::new);
    @Override
    public Type<ProjectorPlacementResult> type() { return TYPE; }

    public static void handle(ProjectorPlacementResult result, IPayloadContext context) {
        context.enqueueWork(() -> ProjectorFrameSelection.placementResult(result));
    }
}
