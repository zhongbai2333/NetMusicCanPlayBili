package com.zhongbai233.net_music_can_play_bili.network;

import com.zhongbai233.net_music_can_play_bili.client.sync.ClientMediaSyncPayload;
import com.zhongbai233.net_music_can_play_bili.media.sync.MediaRequestToken;
import com.zhongbai233.net_music_can_play_bili.media.sync.MonotonicMediaClock;
import com.zhongbai233.net_music_can_play_bili.media.sync.PlaybackSessionId;
import com.zhongbai233.net_music_can_play_bili.media.sync.PlaybackSync;
import com.zhongbai233.net_music_can_play_bili.server.BiliWhitelistManager;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

import java.util.Objects;
import java.util.UUID;

/** 一台设备的播放快照。移动设备或重排队列时保留曲目、传输令牌和播放时钟。 */
record MP4PlaybackSession(UUID sourceId, Location location, int queueIndex, ServerMediaPlayback.ResolvedTrack track,
        int volumePerMille, PlaybackSessionId playbackSessionId, long lastSyncGameTime, long lastFullSyncGameTime,
        MonotonicMediaClock.Anchor playbackClock) {
    MP4PlaybackSession {
        Objects.requireNonNull(playbackSessionId, "playbackSessionId");
        Objects.requireNonNull(playbackClock, "playbackClock");
        if (PlaybackSync.parseTerminalToken(track.playUrl()).isEmpty()) {
            track = new ServerMediaPlayback.ResolvedTrack(track.rawUrl(),
                    PlaybackSync.withTerminalToken(track.playUrl(), MediaRequestToken.random()),
                    track.songName(), track.durationSeconds());
        }
    }

    record Location(ResourceKey<Level> levelKey, UUID ownerId, int sourceType, int sourceEntityId,
            BlockPos sourcePos, int containerSlot) {
        Location {
            if (sourcePos != null) sourcePos = sourcePos.immutable();
        }
    }

    String admittedSourceUrl() {
        return BiliWhitelistManager.playbackIdentity(track.rawUrl(), track.playUrl());
    }

    String sessionId() {
        return playbackSessionId.value();
    }

    long elapsedMillisAtNanos(long nowNanos) {
        return playbackClock.elapsedMillis(nowNanos, Math.max(0L, track.durationSeconds() * 1000L));
    }

    MP4PlaybackSession withVolume(int volume) {
        return new MP4PlaybackSession(sourceId, location, queueIndex, track, Math.clamp(volume, 0, 1000),
                playbackSessionId, lastSyncGameTime, lastFullSyncGameTime, playbackClock);
    }

    MP4PlaybackSession withLastSyncGameTime(long tick) {
        return new MP4PlaybackSession(sourceId, location, queueIndex, track, volumePerMille, playbackSessionId,
                tick, lastFullSyncGameTime, playbackClock);
    }

    MP4PlaybackSession withLastFullSyncGameTime(long tick) {
        return new MP4PlaybackSession(sourceId, location, queueIndex, track, volumePerMille, playbackSessionId,
                lastSyncGameTime, tick, playbackClock);
    }

    MP4PlaybackSession withElapsedAtNanos(long elapsedMillis, long nowNanos, long tick) {
        return new MP4PlaybackSession(sourceId, location, queueIndex, track, volumePerMille, playbackSessionId,
                tick, tick, MonotonicMediaClock.running(Math.max(0L, elapsedMillis), nowNanos));
    }

    MP4PlaybackSession withRefreshedPlayback(String playUrl, String songName, int durationSeconds,
            long elapsedMillis, long nowNanos, long tick) {
        var refreshed = new ServerMediaPlayback.ResolvedTrack(track.rawUrl(),
                PlaybackSync.withTerminalToken(playUrl, MediaRequestToken.random()),
                songName != null ? songName : track.songName(), Math.max(0, durationSeconds));
        return new MP4PlaybackSession(sourceId, location, queueIndex, refreshed, volumePerMille, playbackSessionId,
                tick, tick, MonotonicMediaClock.running(Math.max(0L, elapsedMillis), nowNanos));
    }

    MP4PlaybackSession withQueueIndex(int index, long tick) {
        return new MP4PlaybackSession(sourceId, location, Math.max(0, index), track, volumePerMille,
                playbackSessionId, tick, tick, playbackClock);
    }

    MP4PlaybackSession resetToStart(long tick) {
        return new MP4PlaybackSession(sourceId, location, queueIndex, track, volumePerMille, playbackSessionId,
                tick, tick, MonotonicMediaClock.paused(0L));
    }

    MP4PlaybackSession asItemSource(ServerLevel level, int entityId, BlockPos pos, long tick) {
        return withSource(new Location(level.dimension(), location.ownerId(), ClientMediaSyncPayload.SOURCE_ITEM,
                entityId, pos, -1), tick);
    }

    MP4PlaybackSession asPlayerSource(ServerPlayer player, long tick) {
        return withSource(new Location(player.level().dimension(), player.getUUID(), ClientMediaSyncPayload.SOURCE_PLAYER,
                player.getId(), player.blockPosition(), -1), tick);
    }

    MP4PlaybackSession asBlockSource(ServerLevel level, BlockPos pos, int slot, long tick) {
        return withSource(new Location(level.dimension(), location.ownerId(), ClientMediaSyncPayload.SOURCE_BLOCK,
                -1, pos, slot), tick);
    }

    MP4PlaybackSession asContainerEntitySource(ServerLevel level, Entity entity, int slot, long tick) {
        return withSource(new Location(level.dimension(), location.ownerId(), ClientMediaSyncPayload.SOURCE_CONTAINER_ENTITY,
                entity.getId(), entity.blockPosition(), slot), tick);
    }

    MP4PlaybackSession fromResolved(ServerLevel level, MP4DeviceLocationIndex.ResolvedLocation resolved, long tick) {
        UUID owner = resolved.sourceType() == ClientMediaSyncPayload.SOURCE_PLAYER && resolved.ownerId() != null
                ? resolved.ownerId() : location.ownerId();
        return withSource(new Location(level.dimension(), owner, resolved.sourceType(), resolved.sourceEntityId(),
                resolved.sourcePos(), resolved.containerSlot()), tick);
    }

    private MP4PlaybackSession withSource(Location source, long tick) {
        return new MP4PlaybackSession(sourceId, source, queueIndex, track, volumePerMille, playbackSessionId,
                tick, tick, playbackClock);
    }
}
