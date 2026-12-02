package com.zhongbai233.net_music_can_play_bili.network;

import com.zhongbai233.net_music_can_play_bili.blockentity.ProjectionFrame;
import com.zhongbai233.net_music_can_play_bili.blockentity.ProjectorPlacement;
import com.zhongbai233.net_music_can_play_bili.item.ProjectorBlockItem;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.TriState;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.jspecify.annotations.Nullable;

/** 第三次点击前登记幕布。只有接下来同一只手对同一格的正常方块放置可以使用这组选区。 */
public record ProjectorPlacementPacket(Identifier dimension, BlockPos pos, boolean offHand, ProjectionFrame frame,
        int requestId) implements CustomPacketPayload {
    public static final Type<ProjectorPlacementPacket> TYPE = new Type<>(NetworkPayloadIds.id("projector_place"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ProjectorPlacementPacket> STREAM_CODEC = StreamCodec.composite(
            Identifier.STREAM_CODEC, ProjectorPlacementPacket::dimension, BlockPos.STREAM_CODEC, ProjectorPlacementPacket::pos,
            ByteBufCodecs.BOOL, ProjectorPlacementPacket::offHand, ProjectionFrame.STREAM_CODEC, ProjectorPlacementPacket::frame,
            ByteBufCodecs.VAR_INT, ProjectorPlacementPacket::requestId, ProjectorPlacementPacket::new);
    private static final Map<ServerPlayer, Pending> PENDING = new WeakHashMap<>();
    private static final List<Runnable> PLACED = new ArrayList<>();

    private record Pending(ProjectorPlacementPacket packet, Item item, int tick) {}

    @Override
    public Type<ProjectorPlacementPacket> type() { return TYPE; }

    /** 只登记这次放置的参数，方块、物品消耗和领地检查都走原版放置事务。 */
    public static void handle(ProjectorPlacementPacket packet, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) return;
        PENDING.remove(player);
        var level = player.level();
        var hand = packet.offHand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        Item item = player.getItemInHand(hand).getItem();
        if (packet.requestId <= 0 || !(item instanceof ProjectorBlockItem) || !player.isAlive() || !player.mayBuild()
                || !level.dimension().identifier().equals(packet.dimension) || !level.hasChunkAt(packet.pos)
                || !player.isWithinBlockInteractionRange(packet.pos, 1)
                || !packet.frame.isValid()) {
            packet.reply(player, false);
            return;
        }
        PENDING.put(player, new Pending(packet, item, player.tickCount));
    }

    /** 安装点击只使用手里的投影仪，避免箱子或音源先消耗同一次右键。 */
    public static void mountingInteraction(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        var pending = PENDING.get(player);
        if (pending != null && event.getItemStack().getItem() == pending.item
                && pending.packet.offHand == (event.getHand() == InteractionHand.OFF_HAND)
                && pending.packet.pos.equals(new BlockPlaceContext(player, event.getHand(), event.getItemStack(), event.getHitVec()).getClickedPos()))
            event.setUseBlock(TriState.FALSE);
    }

    /** 异常位置、换手、切换世界或超时都不能把选区写到另一台设备。 */
    public static @Nullable ProjectorPlacementPacket take(ServerPlayer player, BlockPlaceContext context) {
        var pending = PENDING.remove(player);
        if (pending == null) return null;
        var packet = pending.packet;
        var level = player.level();
        if (player.isAlive() && player.mayBuild() && !player.isShiftKeyDown() && player.tickCount - pending.tick < 20
                && context.getItemInHand().getItem() == pending.item
                && packet.offHand == (context.getHand() == InteractionHand.OFF_HAND) && packet.pos.equals(context.getClickedPos())
                && level.dimension().identifier().equals(packet.dimension) && player.mayInteract(level, packet.pos))
            return packet;
        packet.reply(player, false);
        return null;
    }

    /** 到本刻末确认放置没有被其他模组撤销，再写幕布并让客户端结束选区。 */
    public void placed(ServerPlayer player, @Nullable BlockEntity entity) {
        if (!(entity instanceof ProjectorPlacement projector)) {
            reply(player, false);
            return;
        }
        var level = player.level();
        PLACED.add(() -> {
            boolean present = level.hasChunkAt(pos) && !entity.isRemoved() && level.getBlockEntity(pos) == entity;
            if (present) projector.applyFrame(frame);
            reply(player, present);
        });
    }

    private void reply(ServerPlayer player, boolean placed) {
        PacketDistributor.sendToPlayer(player, new ProjectorPlacementResult(requestId, placed));
    }

    /** 命中可交互方块或被领地保护拦下时不会进入物品放置，允许玩家保留两角重试。 */
    public static void tick(ServerTickEvent.Post event) {
        PENDING.entrySet().removeIf(entry -> {
            if (entry.getKey().tickCount - entry.getValue().tick < 20 && !entry.getKey().isRemoved()) return false;
            if (!entry.getKey().isRemoved()) entry.getValue().packet.reply(entry.getKey(), false);
            return true;
        });
        if (!PLACED.isEmpty()) {
            var pending = List.copyOf(PLACED);
            PLACED.clear();
            pending.forEach(Runnable::run);
        }
    }

    public static void shutdown(ServerStoppingEvent event) {
        PENDING.clear();
        PLACED.clear();
    }
}
