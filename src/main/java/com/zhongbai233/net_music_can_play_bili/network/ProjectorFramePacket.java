package com.zhongbai233.net_music_can_play_bili.network;

import com.zhongbai233.net_music_can_play_bili.blockentity.ProjectorPlacement;
import com.zhongbai233.net_music_can_play_bili.blockentity.ProjectionFrame;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** 玩家在设备旁开始框选，再从幕布附近提交两角。只向同一维度的原设备写入。 */
public record ProjectorFramePacket(BlockPos pos, boolean cancel, Optional<ProjectionFrame> frame) implements CustomPacketPayload {
    public static final Type<ProjectorFramePacket> TYPE = new Type<>(NetworkPayloadIds.id("projector_frame"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ProjectorFramePacket> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, ProjectorFramePacket::pos, ByteBufCodecs.BOOL, ProjectorFramePacket::cancel,
            ByteBufCodecs.optional(ProjectionFrame.STREAM_CODEC),
            ProjectorFramePacket::frame, ProjectorFramePacket::new);
    private static final Map<ServerPlayer, WeakReference<BlockEntity>> EDITING = new WeakHashMap<>();

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** 在服务器主线程核验起点、权限和选区，然后同步给所有跟踪设备的玩家。 */
    public static void handle(ProjectorFramePacket packet, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) {
            return;
        }
        var previous = EDITING.remove(player);
        if (packet.cancel()) {
            return;
        }
        var level = player.level();
        BlockPos pos = packet.pos();
        boolean starting = packet.frame().isEmpty();
        if (!player.isAlive() || !player.mayBuild()
                || (starting && player.position().distanceToSqr(Vec3.atCenterOf(pos)) > 64)
                || (!starting && previous == null)
                || !level.hasChunkAt(pos) || !player.mayInteract(level, pos)) {
            player.sendOverlayMessage(Component.translatable("gui.net_music_can_play_bili.frame.rejected"));
            return;
        }
        BlockEntity target = level.getBlockEntity(pos);
        if (target instanceof ProjectorPlacement projector) {
            if (starting) {
                EDITING.put(player, new WeakReference<>(target));
                return;
            }
            ProjectionFrame selected = packet.frame().orElseThrow();
            if (previous.get() == target && selected.isValid() && selected.cornerWithinReach(pos, player.getEyePosition())) {
                projector.applyFrame(selected);
                player.sendOverlayMessage(Component.translatable("gui.net_music_can_play_bili.frame.saved"));
                return;
            }
        }
        player.sendOverlayMessage(Component.translatable("gui.net_music_can_play_bili.frame.rejected"));
    }
}
