package com.zhongbai233.net_music_can_play_bili.media.audio;

import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerDiffraction;
import com.zhongbai233.net_music_can_play_bili.bili.BiliConfig;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerArrival;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.lwjgl.openal.ALC10;

import java.util.ArrayDeque;
import java.util.LinkedHashSet;

/** 单条反射或绕射的独立空间声源。它只读取干声历史，不能改变播放器时钟。 */
final class SpeakerReflectionVoice<P extends SpeakerArrival> {
    private static final int BLOCK = 256;
    private static final int BUFFERS = 24;
    private static final LinkedHashSet<SpeakerReflectionVoice<?>> ACTIVE = new LinkedHashSet<>();
    private static long retryAfter;
    private final long context = ALC10.alcGetCurrentContext();
    private final OpenALSpatialAudio owner;
    private final int rate;
    private final SpeakerReflectionTap tap;
    private final float[] pcm = new float[BLOCK];
    private final int[] buffers = new int[BUFFERS];
    private final ArrayDeque<Integer> available = new ArrayDeque<>(BUFFERS);
    private final int source;
    private volatile boolean closed;
    private P target;
    private long next = -1;
    private long fadeOutStart;
    private long lastMixSample = -1;
    private boolean playing;
    private Vec3 placedAt;
    private float nativeGain = Float.NaN;

    private SpeakerReflectionVoice(OpenALSpatialAudio owner, P path, int source, int rate) {
        this.owner = owner;
        this.source = source;
        this.rate = rate;
        target = path;
        tap = new SpeakerReflectionTap(path, rate);
        tap.move(path, 1, 0, -1);
    }

    static synchronized <P extends SpeakerArrival> SpeakerReflectionVoice<P> acquire(OpenALSpatialAudio owner, P path, int rate) {
        int limit = BiliConfig.acousticPathLimit();
        if (System.nanoTime() < retryAfter) return null;
        if (ACTIVE.size() >= limit && !releaseOneReflection(!(path instanceof SpeakerDiffraction))) return null;
        OpenALSpatialAudio.clearAlErrors();
        int source = AL10.alGenSources();
        if (AL10.alGetError() != AL10.AL_NO_ERROR || source == 0) {
            if (source != 0) AL10.alDeleteSources(source);
            ReflectionPerformanceMonitor.CLIENT.devicePressure();
            retryAfter = System.nanoTime() + 1_000_000_000L;
            return null;
        }
        var voice = new SpeakerReflectionVoice<>(owner, path, source, rate);
        AL10.alGenBuffers(voice.buffers);
        if (AL10.alGetError() != AL10.AL_NO_ERROR) {
            voice.dispose();
            ReflectionPerformanceMonitor.CLIENT.devicePressure();
            retryAfter = System.nanoTime() + 1_000_000_000L;
            return null;
        }
        voice.refillPool();
        AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_FALSE);
        AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 0);
        OpenALSpatialAudio.forceSourceSpatialize(source);
        ACTIVE.add(voice);
        return voice;
    }

    /** 调低预算时先回收反射，仍超额时绕射降为直达声中的绕行分量。 */
    static synchronized void enforceBudget() {
        while (ACTIVE.size() > BiliConfig.acousticPathLimit()) {
            if (releaseOneReflection(false)) continue;
            var it = ACTIVE.iterator();
            if (!it.hasNext()) break;
            var voice = it.next();
            it.remove();
            voice.dispose();
        }
    }

    private static boolean releaseOneReflection(boolean fadingOnly) {
        for (var it = ACTIVE.iterator(); it.hasNext();) {
            var voice = it.next();
            if (!(voice.target instanceof SpeakerDiffraction) && (!fadingOnly || voice.fadeOutStart != 0)
                    && voice.context == ALC10.alcGetCurrentContext()) {
                it.remove();
                voice.dispose();
                return true;
            }
        }
        return false;
    }

    /** 主输出资源不足时在当前设备回收一个辅助音源，并留出主输出分配窗口。 */
    static synchronized boolean yieldToPrimary() {
        for (var iterator = ACTIVE.iterator(); iterator.hasNext();) {
            var voice = iterator.next();
            if (voice.context == ALC10.alcGetCurrentContext()) {
                iterator.remove();
                voice.dispose();
                retryAfter = System.nanoTime() + 1_000_000_000L;
                return true;
            }
        }
        return false;
    }

    static synchronized void release(SpeakerReflectionVoice<?> voice) {
        if (ACTIVE.remove(voice)) voice.dispose();
    }

    private synchronized void dispose() {
        closed = true;
        playing = false;
        if (!MinecraftOpenAlContext.ensure("speaker reflection release") || context != ALC10.alcGetCurrentContext()) return;
        // 直接删除声源可解绑所有队列，让主输出立即复用设备名额。
        AL10.alDeleteSources(source);
        for (int buffer : buffers) if (buffer != 0) AL10.alDeleteBuffers(buffer);
        OpenALSpatialAudio.clearAlErrors();
    }

    boolean closed() {
        return closed;
    }

    P path() {
        return target;
    }

    boolean audible() {
        return playing && !closed;
    }

    void move(P path) {
        tap.move(path, 1, 0, next);
        follow(path);
    }

    /** 方向合并时各输入自行滤波，原生声源只跟随代表点。 */
    void follow(P path) {
        target = path;
        fadeOutStart = 0;
    }

    long nextSample() {
        return next;
    }

    /** 一个输入的时间线被撤销后，丢弃已排入设备的组合缓冲。 */
    void realign() {
        next = -1;
    }

    /** 撤销的路径用原生增益淡出，已经交给设备的缓冲也随之变弱。 */
    boolean pump(SpeakerSampleHistory history, float baseGain, boolean wanted, boolean dryPlaying) {
        return pump(history, null, baseGain, wanted, dryPlaying, owner.nativePlaybackSample());
    }

    boolean pump(SpeakerSampleHistory history, SpeakerReflectionGroup group, float baseGain, boolean wanted,
                 boolean dryPlaying, long dry) {
        long now = System.nanoTime();
        if (!wanted && fadeOutStart == 0) fadeOutStart = now;
        float fade = fadeOutStart == 0 ? 1 : Math.max(0, 1 - (now - fadeOutStart) / 50_000_000f);
        if (fade == 0) return false;
        synchronized (this) {
            if (closed || context != ALC10.alcGetCurrentContext()) return false;
            int processed = AL10.alGetSourcei(source, AL10.AL_BUFFERS_PROCESSED);
            while (processed-- > 0) available.addLast(AL10.alSourceUnqueueBuffers(source));
            int queued = BUFFERS - available.size();
            long first = next - (long) queued * BLOCK;
            int state = AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE);
            long cursor = first + AL10.alGetSourcei(source, AL11.AL_SAMPLE_OFFSET);
            boolean align = next < 0 || (dryPlaying && (state != AL10.AL_PLAYING || Math.abs(cursor - dry) > BLOCK * 2));
            if (align) {
                AL10.alSourceStop(source);
                AL10.alSourcei(source, AL10.AL_BUFFER, 0);
                refillPool();
                next = Math.floorDiv(dry, BLOCK) * BLOCK;
                if (group == null) tap.align(next);
                else group.align(next);
            }
            var p = target.point();
            if (!p.equals(placedAt)) {
                AL10.alSource3f(source, AL10.AL_POSITION, (float) p.x, (float) p.y, (float) p.z);
                placedAt = p;
            }
            float gain = Math.clamp(baseGain * fade, 0, 1);
            if (gain != nativeGain) {
                AL10.alSourcef(source, AL10.AL_GAIN, gain);
                nativeGain = gain;
            }
            long limit = group == null ? tap.limit(history, next) : group.limit(next);
            if (!dryPlaying) limit = Math.ceilDiv(limit, BLOCK) * BLOCK;
            // 一般预排约 63 ms。低帧率下按两次更新间的媒体样本间隔留两帧余量。
            if (group != null && dryPlaying) {
                long interval = lastMixSample < 0 ? 0 : Math.max(0, dry - lastMixSample);
                long lead = Math.clamp(2 * interval + 2 * BLOCK, rate / 16, rate / 8);
                limit = Math.min(limit, dry + lead);
                lastMixSample = dry;
            }
            while (!available.isEmpty() && next + BLOCK <= limit) {
                if (group == null) tap.render(history, next, pcm);
                else group.render(next, pcm);
                int buffer = available.removeFirst();
                if (group == null) owner.fillBuffer(buffer, pcm, 1);
                else owner.fillReflectionMix(buffer, pcm);
                AL10.alSourceQueueBuffers(source, buffer);
                next += BLOCK;
            }
            if (AL10.alGetError() != AL10.AL_NO_ERROR) return false;
            queued = BUFFERS - available.size();
            if (queued > 0 && (align || state != AL10.AL_PLAYING)) {
                if (align) {
                    long offset = Math.clamp(owner.nativePlaybackSample() - (next - (long) queued * BLOCK), 0, (long) queued * BLOCK - 1);
                    AL10.alSourcei(source, AL11.AL_SAMPLE_OFFSET, (int) offset);
                }
                AL10.alSourcePlay(source);
            }
            playing = queued > 0 && AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE) == AL10.AL_PLAYING;
            return AL10.alGetError() == AL10.AL_NO_ERROR && (dryPlaying || queued > 0);
        }
    }

    private void refillPool() {
        available.clear();
        for (int buffer : buffers) available.addLast(buffer);
    }
}
