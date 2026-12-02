package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.media.audio.SpeakerDirectivity;
import net.minecraft.world.phys.Vec3;
import java.util.List;

/** 经过空气的完整轮廓路径。几何路程差决定时延和各频率的屏障插入损耗。 */
public record SpeakerDiffraction(List<Vec3> points, double delaySeconds, float lowGain, float highGain) implements SpeakerArrival {
    public SpeakerDiffraction {
        points = List.copyOf(points);
    }

    @Override
    public Vec3 point() {
        return points.get(points.size() - 2);
    }

    /** 用菲涅耳数近似单个有效屏障的插入损耗。折线只计一次屏障，不把阶梯的每格当作一堵墙。 */
    static SpeakerDiffraction from(List<Vec3> points) {
        double direct = points.getFirst().distanceTo(points.getLast()), length = 0;
        for (int i = 1; i < points.size(); i++) length += points.get(i - 1).distanceTo(points.get(i));
        double delay = Math.max(0, length - direct) / SpeakerReflection.SOUND_SPEED;
        double distanceGain = direct / length;
        return new SpeakerDiffraction(points, delay, amplitude(delay, 250, distanceGain), amplitude(delay, 4000, distanceGain));
    }

    private static float amplitude(double delay, double hz, double distanceGain) {
        double fresnel = 2 * hz * delay;
        return (float) (distanceGain / Math.sqrt(3 + 20 * fresnel));
    }

    /** 去往第一条棱边的空气路径保留自身的发射频谱，即使最后从另一侧绕到听者。 */
    public SpeakerDiffraction emittedAlong(SpeakerDirectivity pattern) {
        float high = pattern.highGain(points.getFirst(), points.get(1));
        return high == 1 ? this : new SpeakerDiffraction(points, delaySeconds, lowGain, highGain * high);
    }

    /** 辅助音源繁忙时，将透射和绕射的能量并入本音箱的主输出。 */
    public SpeakerTransmission combinedWith(SpeakerTransmission direct) {
        float low = (float) Math.min(1, Math.hypot(direct.gain(), lowGain));
        float high = (float) Math.min(low, Math.hypot(direct.gain() * direct.highGain(), highGain));
        return new SpeakerTransmission(low, high / low);
    }
}
