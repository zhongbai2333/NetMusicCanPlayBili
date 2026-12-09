package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.Vec3;
import com.zhongbai233.net_music_can_play_bili.bili.BiliConfig;
import org.jspecify.annotations.Nullable;

/** 一个实体音箱到本地听者的直达声。由客户端定时采样，在音量更新时按时间平滑过渡。 */
public final class WorldSpeakerAcoustics {
    private final BlockPos speaker;
    private SpeakerTransmission previous = SpeakerTransmission.CLEAR;
    private SpeakerTransmission target = SpeakerTransmission.CLEAR;
    private long nextProbe = Long.MIN_VALUE;
    private long transitionStart;
    private long nextDetour;
    private record RoomSample(Vec3 ear, SpeakerTransmission transmission) {}
    private volatile @Nullable RoomSample roomSample;
    private @Nullable SpeakerDiffractionSearch search;
    private @Nullable SpeakerDiffraction detour;

    public WorldSpeakerAcoustics(BlockPos speaker) {
        this.speaker = speaker.immutable();
    }

    /** 到期时重新检查现有方块，使静止听者也可以听到开门和砌墙的变化。 */
    public boolean probe(LevelReader level, Vec3 listener, long now) {
        if (now < nextProbe) return false;
        nextProbe = now + 200_000_000L;
        SpeakerRayCapture capture = SpeakerRayDebug.isRecording() ? new SpeakerRayCapture() : null;
        SpeakerTransmission next = SpeakerSoundRay.sample(level, listener, speaker, capture);
        roomSample = new RoomSample(listener, next);
        // 薄障碍有时仍透过大半低频，但已削弱人声的高频。此时也检查障碍边缘。
        if (!BiliConfig.speakerDiffractionEnabled || mostlyClear(next)
                || speaker.getCenter().distanceToSqr(listener) > SpeakerDiffractionSearch.RANGE * SpeakerDiffractionSearch.RANGE) {
            search = null;
            detour = null;
            nextDetour = 0;
        } else {
            if (search != null && search.listener.distanceToSqr(listener) > 4) search = null;
            if (detour != null && detour.points().getLast().distanceToSqr(listener) > 4) detour = null;
            if (search == null && now >= nextDetour) search = new SpeakerDiffractionSearch(speaker, listener);
        }
        if (capture != null) SpeakerRayDebug.publish(speaker, listener, capture.segments());
        if (!next.equals(target)) {
            previous = current(now);
            target = next;
            transitionStart = now;
        }
        return true;
    }

    /** 分组复用最近一次几何采样，避免把未采样或快速移动后的音箱归入直通组。 */
    public @Nullable SpeakerTransmission sampledTransmission(Vec3 ear) {
        var sample = roomSample;
        return sample != null && sample.ear().distanceToSqr(ear) <= 4 ? sample.transmission() : null;
    }

    static boolean mostlyClear(SpeakerTransmission transmission) {
        return transmission.gain() > .60f && transmission.gain() * transmission.highGain() > .40f;
    }

    /** 接受调度器的一份预算，和直达声的独立复查周期共存。 */
    public boolean advanceDiffraction(LevelReader world, Vec3 listener, long now) {
        if (search == null) return false;
        if (search.listener.distanceToSqr(listener) > 4) {
            search = null;
            detour = null;
            return false;
        }
        if (search.advance(world, 6)) {
            detour = search.result();
            search = null;
            nextDetour = now + 250_000_000L;
        }
        return true;
    }

    public @Nullable SpeakerDiffraction diffraction() {
        return BiliConfig.speakerDiffractionEnabled ? detour : null;
    }

    /** 使用实际经过的时间，使不同渲染帧率下的门口过渡保持一致。 */
    public SpeakerTransmission current(long now) {
        if (previous.equals(target)) return target;
        float t = Math.clamp((now - transitionStart) / 160_000_000F, 0F, 1F);
        if (t >= 1) {
            previous = target;
            return target;
        }
        return previous.interpolate(target, t * t * (3 - 2 * t));
    }

    /** 关闭效果或停止输出时丢弃旧房间的采样。 */
    public void reset() {
        previous = target = SpeakerTransmission.CLEAR;
        roomSample = null;
        nextProbe = Long.MIN_VALUE;
        search = null;
        detour = null;
        nextDetour = 0;
    }
}
