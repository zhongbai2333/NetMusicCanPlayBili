package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.world.phys.Vec3;

/** 一段实际检查过的直达声路径。两端为世界坐标，标记表示这段是否穿过产生衰减的碰撞形状。 */
record SpeakerRaySegment(Vec3 start, Vec3 end, boolean insideMaterial) {
}
