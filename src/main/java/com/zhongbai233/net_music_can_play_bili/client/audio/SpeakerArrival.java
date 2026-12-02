package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.world.phys.Vec3;

/** 从已混好的实体音箱信号读取的一路间接声，按最后方向、附加时延和分频增益渲染。 */
public interface SpeakerArrival {
    Vec3 point();
    double delaySeconds();
    float lowGain();
    default float midGain() { return lowGain(); }
    float highGain();
}
