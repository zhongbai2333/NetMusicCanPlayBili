package com.zhongbai233.net_music_can_play_bili.network;

import com.mojang.logging.LogUtils;
import com.zhongbai233.net_music_can_play_bili.client.sync.ClientMediaSyncPayload;
import com.zhongbai233.net_music_can_play_bili.link.AudioLinkData;
import com.zhongbai233.net_music_can_play_bili.link.AudioLinkIndex;
import com.zhongbai233.net_music_can_play_bili.link.EquippedMediaItems;
import com.zhongbai233.net_music_can_play_bili.link.HeadphoneAbility;
import com.zhongbai233.net_music_can_play_bili.media.sync.PlaybackSync;
import com.zhongbai233.net_music_can_play_bili.compat.areacontrol.AreaControlAudioCompat;
import com.zhongbai233.net_music_can_play_bili.media.audio.AreaAudioZone;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.slf4j.Logger;

import java.net.URI;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Builds and routes admitted playback updates to public and headphone audiences. */
final class MP4PlaybackAudienceBroadcaster {
    private static final Logger LOGGER = LogUtils.getLogger();

    private final MP4PlaybackSourceSessionRegistry<MP4PlaybackSession> sessions;
    private final double syncRange;

    MP4PlaybackAudienceBroadcaster(
            MP4PlaybackSourceSessionRegistry<MP4PlaybackSession> sessions,
            double syncRange) {
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.syncRange = Math.max(0.0D, syncRange);
    }

    void broadcastAuthorized(ServerLevel level, MP4PlaybackSession session,
            ServerPlayer owner, long nowNanos) {
        long elapsedMillis = session.elapsedMillisAtNanos(nowNanos);
        MP4PlaybackSourceDiscovery.SourcePosition pos = MP4PlaybackSourceDiscovery.sourcePosition(level, session);
        AreaAudioZone sourceZone = AreaControlAudioCompat.zoneAt(level,
                BlockPos.containing(pos.x(), pos.y(), pos.z()));
        MP4PlaybackSyncPacket packet = new MP4PlaybackSyncPacket(
                session.location().ownerId(), session.sourceId(), session.location().sourceType(), pos.entityId(), pos.x(), pos.y(), pos.z(),
                true, session.queueIndex(), session.track().playUrl(), session.admittedSourceUrl(), session.track().songName(),
                session.track().durationSeconds(), session.volumePerMille(), session.sessionId(),
                elapsedMillis, false, sourceZone);
        MP4PlaybackSyncPacket headphonePacket = new MP4PlaybackSyncPacket(
                packet.ownerId(), packet.sourceId(), packet.sourceType(), packet.sourceEntityId(), packet.sourceX(),
                packet.sourceY(), packet.sourceZ(), packet.playing(), packet.queueIndex(), packet.playUrl(),
                packet.rawUrl(), packet.songName(), packet.durationSeconds(), packet.volumePerMille(),
                packet.sessionId(), packet.elapsedMillis(), true, AreaAudioZone.unrestricted());
        Set<UUID> headphoneRecipients = sendToHeadphoneListeners(level, session, pos, headphonePacket);
        routePublic(level, session, pos, owner, headphoneRecipients, packet);
        if (session.location().sourceType() != ClientMediaSyncPayload.SOURCE_PLAYER) {
            LOGGER.trace(
                    "MP4 播放同步下发: owner={} source={} type={} song='{}' session={} elapsed={}ms host={} ownerOnline={} routedToHeadphones={}",
                    session.location().ownerId(), session.sourceId(), session.location().sourceType(), session.track().songName(),
                    session.sessionId(), elapsedMillis, safeHost(session.track().playUrl()),
                    owner != null && owner.level() == level, !headphoneRecipients.isEmpty());
        }
    }

    void broadcastTimeline(ServerLevel level, MP4PlaybackSession session, long nowNanos) {
        if (level == null || session == null) {
            return;
        }
        long elapsedMillis = session.elapsedMillisAtNanos(nowNanos);
        MP4PlaybackSourceDiscovery.SourcePosition pos = MP4PlaybackSourceDiscovery.sourcePosition(level, session);
        AreaAudioZone sourceZone = AreaControlAudioCompat.zoneAt(level,
                BlockPos.containing(pos.x(), pos.y(), pos.z()));
        MP4PlaybackTimelinePacket packet = new MP4PlaybackTimelinePacket(session.sourceId(), session.sessionId(),
                elapsedMillis, session.volumePerMille(), false, sourceZone);
        MP4PlaybackTimelinePacket headphonePacket = new MP4PlaybackTimelinePacket(session.sourceId(),
                session.sessionId(), elapsedMillis, session.volumePerMille(), true,
                AreaAudioZone.unrestricted());
        Set<UUID> headphoneRecipients = sendToHeadphoneListeners(level, session, pos, headphonePacket);
        ServerPlayer owner = level.getServer().getPlayerList().getPlayer(session.location().ownerId());
        routePublic(level, session, pos, owner, headphoneRecipients, packet);
    }

    void broadcastStop(ServerLevel level, MP4PlaybackSession session) {
        if (session != null) {
            broadcastStop(level, session, session.queueIndex());
        }
    }

    void broadcastStop(ServerLevel level, MP4PlaybackSession session, int selectedIndex) {
        if (level == null) {
            return;
        }
        MP4PlaybackSourceDiscovery.SourcePosition pos = MP4PlaybackSourceDiscovery.sourcePosition(level, session);
        MP4PlaybackSyncPacket stop = MP4PlaybackSyncPacket.stop(session.location().ownerId(), session.sourceId(), selectedIndex);
        ServerPlayer owner = level.getServer().getPlayerList().getPlayer(session.location().ownerId());
        if (owner != null && owner.level() == level) {
            PacketDistributor.sendToPlayer(owner, stop);
        }
        for (UUID playerId : AudioLinkIndex.headphonePlayersForMp4(session.sourceId())) {
            if (owner != null && playerId.equals(owner.getUUID())) {
                continue;
            }
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(playerId);
            if (player != null && player.level() == level) {
                PacketDistributor.sendToPlayer(player, stop);
            }
        }
        boolean playerSource = session.location().sourceType() == ClientMediaSyncPayload.SOURCE_PLAYER;
        if (MediaAudienceRoutingPolicy.shouldBroadcastStopNearby(playerSource, session.sessionId())) {
            PacketDistributor.sendToPlayersNear(level, null, pos.x(), pos.y(), pos.z(), syncRange, stop);
        }
    }

    void stopExternalPlaybackForLinkedHeadphones(ServerPlayer actor, UUID deviceId) {
        if (actor == null || deviceId == null || !(actor.level() instanceof ServerLevel level)) {
            return;
        }
        MP4PlaybackSession session = sessions.get(deviceId);
        if (session == null) {
            return;
        }
        MP4PlaybackSourceDiscovery.SourcePosition pos = MP4PlaybackSourceDiscovery.sourcePosition(level, session);
        MP4PlaybackSyncPacket stop = MP4PlaybackSyncPacket.stop(session.location().ownerId(), session.sourceId(), session.queueIndex());
        double rangeSquared = syncRange * syncRange;
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(pos.x(), pos.y(), pos.z()) <= rangeSquared
                    && !isWearingHeadphonesLinkedTo(player, session.sourceId())) {
                PacketDistributor.sendToPlayer(player, stop);
            }
        }
    }

    MP4PlaybackSyncPacket stopPacketFor(UUID deviceId) {
        MP4PlaybackSession session = sessions.get(deviceId);
        if (session != null) {
            return MP4PlaybackSyncPacket.stop(session.location().ownerId(), session.sourceId(), session.queueIndex());
        }
        return MP4PlaybackSyncPacket.stop(deviceId, deviceId, 0);
    }

    private void routePublic(ServerLevel level, MP4PlaybackSession session,
            MP4PlaybackSourceDiscovery.SourcePosition pos, ServerPlayer owner, Set<UUID> headphoneRecipients,
            CustomPacketPayload packet) {
        MediaAudienceRoutingPolicy.PublicRoute route = publicRoute(level, session, owner, headphoneRecipients);
        if (route == MediaAudienceRoutingPolicy.PublicRoute.NEARBY) {
            PacketDistributor.sendToPlayersNear(level, null, pos.x(), pos.y(), pos.z(), syncRange, packet);
        } else if (route == MediaAudienceRoutingPolicy.PublicRoute.OWNER) {
            PacketDistributor.sendToPlayer(owner, packet);
        }
    }

    private static MediaAudienceRoutingPolicy.PublicRoute publicRoute(ServerLevel level,
            MP4PlaybackSession session, ServerPlayer owner, Set<UUID> headphoneRecipients) {
        boolean playerSource = session.location().sourceType() == ClientMediaSyncPayload.SOURCE_PLAYER;
        boolean ownerOnline = owner != null && owner.level() == level;
        boolean ownerReceivedHeadphoneRoute = owner != null && headphoneRecipients.contains(owner.getUUID());
        return MediaAudienceRoutingPolicy.publicRoute(playerSource, session.sessionId(),
                !headphoneRecipients.isEmpty(), ownerOnline, ownerReceivedHeadphoneRoute);
    }

    private static Set<UUID> sendToHeadphoneListeners(ServerLevel level,
            MP4PlaybackSession session, MP4PlaybackSourceDiscovery.SourcePosition pos,
            CustomPacketPayload packet) {
        Set<UUID> recipients = new HashSet<>();
        MP4PlaybackSyncPacket stop = MP4PlaybackSyncPacket.stop(session.location().ownerId(), session.sourceId(), session.queueIndex());
        for (UUID playerId : AudioLinkIndex.headphonePlayersForMp4(session.sourceId())) {
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(playerId);
            if (player == null || player.level() != level) {
                AudioLinkIndex.removeHeadphonePlayer(playerId);
                continue;
            }
            boolean linked = isWearingHeadphonesLinkedTo(player, session.sourceId());
            double distanceSquared = player.distanceToSqr(pos.x(), pos.y(), pos.z());
            if (linked && distanceSquared <= AudioLinkData.MP4_HEADPHONE_RANGE_SQUARED) {
                AudioLinkIndex.updatePlayerHeadphones(player);
                PacketDistributor.sendToPlayer(player, packet);
                recipients.add(playerId);
            } else {
                rejectHeadphoneRoute(player, linked, distanceSquared);
                PacketDistributor.sendToPlayer(player, stop);
            }
        }
        return Set.copyOf(recipients);
    }

    private static void rejectHeadphoneRoute(ServerPlayer player, boolean linked, double distanceSquared) {
        if (linked && distanceSquared > AudioLinkData.MP4_HEADPHONE_RANGE_SQUARED) {
            clearLinkedMp4(player);
            player.sendSystemMessage(Component.translatable(
                    "message.net_music_can_play_bili.headphones.mp4_out_of_range"));
        }
    }

    private static boolean isWearingHeadphonesLinkedTo(ServerPlayer player, UUID deviceId) {
        if (player == null || deviceId == null) {
            return false;
        }
        ItemStack head = EquippedMediaItems.firstHeadphones(player);
        return HeadphoneAbility.has(head) && deviceId.equals(AudioLinkData.readHeadphoneMp4(head));
    }

    private static void clearLinkedMp4(ServerPlayer player) {
        ItemStack head = EquippedMediaItems.firstHeadphones(player);
        if (HeadphoneAbility.has(head)) {
            AudioLinkData.clearHeadphoneMp4(head);
            player.getInventory().setChanged();
            AudioLinkIndex.removeHeadphonePlayer(player);
            AudioLinkIndex.updatePlayerHeadphones(player);
        }
    }

    private static String safeHost(String value) {
        if (value == null || value.isBlank()) {
            return "unknown";
        }
        try {
            String stripped = PlaybackSync.strip(value);
            String host = URI.create(stripped != null ? stripped : value).getHost();
            return host == null || host.isBlank() ? "unknown" : host;
        } catch (Exception ignored) {
            return "unknown";
        }
    }

}
