package com.zhongbai233.net_music_can_play_bili.network;

import com.zhongbai233.net_music_can_play_bili.media.sync.MonotonicMediaClock;

import com.github.tartaricacid.netmusic.item.ItemMusicCD;
import com.zhongbai233.net_music_can_play_bili.item.MP4Item;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/** Applies MP4 queue decisions to sessions, device state, and playback progress. */
final class MP4PlaybackQueueController {
    private final MP4PlaybackSourceSessionRegistry<MP4PlaybackSession> sessions;
    private final MP4FailureRecovery recovery;
    private final Consumer<UUID> resolveInvalidator;
    private final MP4PlaybackProgressPersistence progress;
    private final SessionPublisher sessionPublisher;
    private final SessionStopPublisher stopPublisher;
    private final PlaybackStarter playbackStarter;

    MP4PlaybackQueueController(
            MP4PlaybackSourceSessionRegistry<MP4PlaybackSession> sessions,
            MP4FailureRecovery recovery,
            Consumer<UUID> resolveInvalidator,
            MP4PlaybackProgressPersistence progress,
            SessionPublisher sessionPublisher,
            SessionStopPublisher stopPublisher,
            PlaybackStarter playbackStarter) {
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.recovery = Objects.requireNonNull(recovery, "recovery");
        this.resolveInvalidator = Objects.requireNonNull(resolveInvalidator, "resolveInvalidator");
        this.progress = Objects.requireNonNull(progress, "progress");
        this.sessionPublisher = Objects.requireNonNull(sessionPublisher, "sessionPublisher");
        this.stopPublisher = Objects.requireNonNull(stopPublisher, "stopPublisher");
        this.playbackStarter = Objects.requireNonNull(playbackStarter, "playbackStarter");
    }

    void reconcileQueueChange(ServerPlayer owner, UUID deviceId, List<ItemStack> newQueue, int removedIndex) {
        if (owner == null || deviceId == null || !(owner.level() instanceof ServerLevel level)) {
            return;
        }
        MP4PlaybackSession session = sessions.get(deviceId);
        if (session == null) {
            return;
        }
        List<ItemStack> safeNewQueue = newQueue != null ? newQueue : List.of();
        MP4PlaybackQueuePolicy.Reconciliation reconciliation = MP4PlaybackQueuePolicy.reconcile(
                session.queueIndex(), session.track().rawUrl(), sourceUrls(safeNewQueue), removedIndex);
        long nowNanos = MonotonicMediaClock.nowNanos();
        long gameTime = MonotonicMediaClock.nowTick();
        if (reconciliation.action() == MP4PlaybackQueuePolicy.ReconcileAction.KEEP) {
            return;
        }
        if (reconciliation.action() == MP4PlaybackQueuePolicy.ReconcileAction.REMAP) {
            remapSession(level, deviceId, session, reconciliation.selectedIndex(), nowNanos, gameTime);
            return;
        }
        stopRemovedSession(level, deviceId, session, safeNewQueue, reconciliation.selectedIndex());
    }

    boolean tryAdvanceQueue(ServerLevel level, ItemStack stack, MP4PlaybackSession session) {
        MP4DeviceStateStore.DeviceEntry deviceEntry = MP4DeviceStateStore.getOrCreate(level, session.sourceId(), stack);
        List<ItemStack> queue = queueForDevice(deviceEntry, stack);
        MP4Item.State state = deviceEntry.state();
        MP4PlaybackQueuePolicy.Completion completion = MP4PlaybackQueuePolicy.completion(
                session.queueIndex(), queue.size(), state.repeatMode(), state.shuffle(),
                java.util.concurrent.ThreadLocalRandom.current().nextInt());
        if (!completion.shouldAdvance()) {
            return false;
        }
        int nextIndex = completion.nextIndex();
        progress.selectQueueEntry(level, session.sourceId(), state, queue, nextIndex, 0, state.volumePerMille(), true);
        MP4PlaybackSourceDiscovery.markContainerChanged(level, session);
        recovery.beginAutomatic(session.sourceId(), sourceUrls(queue));
        playbackStarter.start(level, stack, session.location().ownerId(), session.sourceId(), session.location().sourceType(),
                session.location().sourceEntityId(), session.location().sourcePos(), session.location().containerSlot());
        return true;
    }

    static int durationSeconds(List<ItemStack> queue, int queueIndex) {
        if (queue == null || queueIndex < 0 || queueIndex >= queue.size()) {
            return 0;
        }
        @SuppressWarnings("null")
        ItemMusicCD.SongInfo songInfo = ItemMusicCD.getSongInfo(queue.get(queueIndex));
        return songInfo != null ? Math.max(0, songInfo.songTime) : 0;
    }

    static List<ItemStack> queueForDevice(MP4DeviceStateStore.DeviceEntry entry, ItemStack stack) {
        List<ItemStack> itemQueue = MP4Item.readQueue(stack);
        if (!itemQueue.isEmpty()) {
            return itemQueue;
        }
        return entry != null ? entry.queue() : List.of();
    }

    private void remapSession(ServerLevel level, UUID deviceId, MP4PlaybackSession session,
            int newIndex, long nowNanos, long gameTime) {
        MP4PlaybackSession remapped = session.withQueueIndex(newIndex, gameTime);
        if (!sessions.replace(deviceId, session, remapped)) {
            return;
        }
        progress.recordPlaying(level, remapped, nowNanos);
        progress.flush(level, deviceId);
        sessionPublisher.publish(level, remapped, nowNanos);
    }

    private void stopRemovedSession(ServerLevel level, UUID deviceId, MP4PlaybackSession session,
            List<ItemStack> newQueue, int selectedIndex) {
        if (!sessions.remove(deviceId, session)) {
            return;
        }
        resolveInvalidator.accept(deviceId);
        MP4Item.State state = MP4DeviceStateStore.getOrCreate(level, deviceId, ItemStack.EMPTY).state();
        progress.selectQueueEntry(level, deviceId, state, newQueue, selectedIndex,
                durationSeconds(newQueue, selectedIndex), session.volumePerMille(), false);
        stopPublisher.publish(level, session, selectedIndex);
    }

    static List<String> sourceUrls(List<ItemStack> queue) {
        List<String> urls = new ArrayList<>(queue.size());
        for (ItemStack stack : queue) {
            @SuppressWarnings("null")
            ItemMusicCD.SongInfo songInfo = ItemMusicCD.getSongInfo(stack);
            urls.add(songInfo != null ? songInfo.songUrl : null);
        }
        return urls;
    }

    @FunctionalInterface
    interface SessionPublisher {
        void publish(ServerLevel level, MP4PlaybackSession session, long nowNanos);
    }

    @FunctionalInterface
    interface SessionStopPublisher {
        void publish(ServerLevel level, MP4PlaybackSession session, int selectedIndex);
    }

    @FunctionalInterface
    interface PlaybackStarter {
        void start(ServerLevel level, ItemStack stack, UUID ownerId, UUID sourceId, int sourceType,
                int sourceEntityId, BlockPos sourcePos, int containerSlot);
    }
}
