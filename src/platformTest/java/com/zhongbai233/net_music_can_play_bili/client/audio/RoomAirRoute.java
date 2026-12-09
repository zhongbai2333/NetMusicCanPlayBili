package com.zhongbai233.net_music_can_play_bili.client.audio;

/**
 * 表示音箱与耳位之间的保守方块级空气连通结果。
 * 此结果仅对本次已读取的几何成立。方块或区块变化后须重查。
 */
enum RoomAirRoute {
    /** 两侧的宽松搜索相遇，可继续做声学估算；薄形状和具体传播仍需射线确认。 */
    CONNECTED,
    /** 至少一侧的整个可达分量被已知的满碰撞方块包住，可以排除本次几何模型中的空气路径。 */
    SEALED,
    /** 达到读取预算或碰到已知体积边界，调用方保留正常混响估算。 */
    UNKNOWN
}
