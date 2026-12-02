package com.zhongbai233.net_music_can_play_bili.blockentity;

/** 两种投影仪共用的幕布位置和尺寸；原有滑块与两点框选编辑同一组值。 */
public interface ProjectorPlacement {
    float getProjectionYaw();
    void setProjectionYaw(float yaw);
    float getProjectionPitch();
    void setProjectionPitch(float pitch);
    float getProjectionScale();
    void setProjectionScale(float scale);
    float getProjectionHeight();
    void setProjectionHeight(float height);
    float getProjectionDistanceX();
    void setProjectionDistanceX(float offset);
    float getProjectionDistanceZ();
    void setProjectionDistanceZ(float offset);
    float getFrameAspect();
    void applyFrame(ProjectionFrame frame);
}
