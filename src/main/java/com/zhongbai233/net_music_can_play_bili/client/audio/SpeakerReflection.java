package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.media.audio.SpeakerDirectivity;
import com.zhongbai233.net_music_can_play_bili.bili.BiliConfig;
import com.zhongbai233.net_music_can_play_bili.media.audio.AudioPlaybackRange;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** 一条已通过表面和传播段透射检查的路径，三个频段的增益均相对于未遮挡的音箱。 */
public record SpeakerReflection(Vec3 source, Vec3 point, Vec3 listener, Direction normal, String materialKey,
        double delaySeconds, float lowGain, float midGain, float highGain, @Nullable SpeakerReflectionContact firstBounce) implements SpeakerArrival {
    public static final int MAX_DISTANCE = 32;
    static final int MAX_SIDE_PATHS = 2;
    /** 两条侧面、一个地面、一个顶面，加一条可选的墙角二次反射。 */
    public static final int MAX_PER_SPEAKER = MAX_SIDE_PATHS + 3;
    public static final int MAX_VOICES = BiliConfig.MAX_ACOUSTIC_PATHS;
    public static final double SOUND_SPEED = AudioPlaybackRange.SOUND_SPEED;

    public SpeakerReflection(Vec3 source, Vec3 point, Vec3 listener, Direction normal, String materialKey,
            double delaySeconds, float lowGain, float highGain) {
        this(source, point, listener, normal, materialKey, delaySeconds, lowGain, highGain, null);
    }

    public SpeakerReflection(Vec3 source, Vec3 point, Vec3 listener, Direction normal, String materialKey,
            double delaySeconds, float lowGain, float highGain, @Nullable SpeakerReflectionContact firstBounce) {
        this(source, point, listener, normal, materialKey, delaySeconds, lowGain, lowGain, highGain, firstBounce);
    }

    /** 按整条折线的长度确定到达时间，两处接触的材质振幅相乘。 */
    static @Nullable SpeakerReflection fromContacts(Vec3 source, Vec3 listener, double direct,
            @Nullable SpeakerReflectionContact first, SpeakerReflectionContact last) {
        double length = first == null ? source.distanceTo(last.point())
                : source.distanceTo(first.point()) + first.point().distanceTo(last.point());
        length += last.point().distanceTo(listener);
        if (length > MAX_DISTANCE) return null;
        float distanceGain = (float) (Math.max(1, direct) / Math.max(1, length));
        return new SpeakerReflection(source, last.point(), listener, last.normal(), last.materialKey(),
                Math.max(0, length - direct) / SOUND_SPEED,
                distanceGain * last.reflectedLow() * (first == null ? 1 : first.reflectedLow()),
                distanceGain * last.reflectedMid() * (first == null ? 1 : first.reflectedMid()),
                distanceGain * last.reflectedHigh() * (first == null ? 1 : first.reflectedHigh()), first);
    }

    public boolean sameWall(SpeakerReflection other) {
        return normal == other.normal && point.get(normal.getAxis()) == other.point.get(normal.getAxis());
    }

    /** 同一面墙上可以同时到达一次和二次反射，原生音源按有序的面组合跟踪。 */
    public boolean sameRoute(SpeakerReflection other) {
        if (!sameWall(other)) return false;
        if (firstBounce == null || other.firstBounce == null) return firstBounce == other.firstBounce;
        Direction n = firstBounce.normal();
        return n == other.firstBounce.normal()
                && firstBounce.point().get(n.getAxis()) == other.firstBounce.point().get(n.getAxis());
    }

    /** 二次反射取靠近音箱的第一面墙；最后一面墙只决定到耳方向。 */
    public SpeakerReflection emittedAlong(SpeakerDirectivity pattern) {
        float high = pattern.highGain(source, firstBounce == null ? point : firstBounce.point());
        return high == 1 ? this : scaled(1, high);
    }

    public SpeakerReflection scaled(float low, float high) {
        return new SpeakerReflection(source, point, listener, normal, materialKey, delaySeconds,
                lowGain * low, midGain * (float) Math.sqrt(low * high), highGain * high, firstBounce);
    }
}
