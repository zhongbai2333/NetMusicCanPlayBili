package com.zhongbai233.net_music_can_play_bili.media.audio;

import net.minecraft.world.phys.Vec3;
import org.joml.Vector3fc;

/**
 * 箱体在世界坐标中的发声方向。横向的高频覆盖比纵向更宽，竖轴随箱体俯仰。
 * @param front 网罩正前方的单位向量，全向音源用零向量
 * @param up 与网罩法线正交的箱体竖轴，两端的响应相同，全向音源用零向量
 */
public record SpeakerDirectivity(Vec3 front, Vec3 up) {
    public static final SpeakerDirectivity OMNI = new SpeakerDirectivity(Vec3.ZERO, Vec3.ZERO);

    /** 三个有符号单位分量各占一字节。零保留给尚未加载过朝向的旧端点。 */
    public static int pack(Vector3fc normal) {
        return (Math.round(normal.x() * 127) & 255) << 16
                | (Math.round(normal.y() * 127) & 255) << 8 | (Math.round(normal.z() * 127) & 255);
    }

    /** 高字节记录横轴在水平面内的角度。横轴正反等效，半圈分成 255 份，零留给旧存档。 */
    public static int pack(Vector3fc normal, Vector3fc right) {
        int heading = (int) Math.round(Math.atan2(right.z(), right.x()) * 255 / Math.PI);
        return (1 + Math.floorMod(heading, 255)) << 24 | pack(normal);
    }

    /** 只在音箱改变朝向时还原单位向量。 */
    public static Vec3 axis(int packed) {
        return (packed & 0xffffff) == 0 ? Vec3.ZERO
                : new Vec3((byte) (packed >> 16), (byte) (packed >> 8), (byte) packed).normalize();
    }

    /** 一次解出正交的发声坐标系，吊装音箱垂直向下时仍能区分横轴和竖轴。 */
    public static SpeakerDirectivity unpack(int packed) {
        Vec3 front = axis(packed);
        if (front.equals(Vec3.ZERO)) return OMNI;
        int heading = packed >>> 24;
        if (heading == 0) return fromFront(front);
        double radians = (heading - 1) * (Math.PI / 255);
        Vec3 right = new Vec3(Math.cos(radians), 0, Math.sin(radians));
        return new SpeakerDirectivity(front, right.cross(front).normalize());
    }

    /** 只有网罩法线的旧端点按原来的正立箱体恢复横轴，正上或正下使用世界 X 轴。 */
    public static SpeakerDirectivity fromFront(Vec3 front) {
        front = front.normalize();
        if (front.equals(Vec3.ZERO)) return OMNI;
        Vec3 right = front.x == 0 && front.z == 0 ? new Vec3(1, 0, 0) : new Vec3(-front.z, 0, front.x);
        return new SpeakerDirectivity(front, right.cross(front).normalize());
    }

    /** 反射和绕射共用从真实声源到第一处接触点的出射角。 */
    public float highGain(Vec3 source, Vec3 firstPoint) {
        return highGain(firstPoint.x - source.x, firstPoint.y - source.y, firstPoint.z - source.z);
    }

    /** 输入为从音箱到路径第一段终点的位移。低频全向，正前方与正后方沿用原来的参考增益。 */
    public float highGain(double dx, double dy, double dz) {
        if (front.equals(Vec3.ZERO)) return 1;
        double lengthSquared = dx * dx + dy * dy + dz * dz;
        if (lengthSquared < 1e-10) return 1;
        double inverseLength = 1 / Math.sqrt(lengthSquared);
        double cosine = Math.clamp((front.x * dx + front.y * dy + front.z * dz) * inverseLength, -1, 1);
        double vertical = (up.x * dx + up.y * dy + up.z * dz) * inverseLength;
        double verticalSquared = Math.min(1 - cosine * cosine, vertical * vertical);
        double horizontalSquared = 1 - cosine * cosine - verticalSquared;
        double response = 1 - .24 * (1 - cosine);
        return (float) (response * response * (1 + .10 * horizontalSquared - .35 * verticalSquared));
    }
}
