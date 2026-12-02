package com.zhongbai233.net_music_can_play_bili.media.audio;

import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerReflection;

/** 同一输出方向里的一条声路。它从所属音箱的历史读取两段频带，跳播或设备重建会更换历史。 */
final class SpeakerReflectionInput {
    final OpenALSpatialAudio speaker;
    final SpeakerSampleHistory history;
    final SpeakerReflectionTap tap;
    SpeakerReflection path;
    boolean staged;
    long retireAt = -1;

    SpeakerReflectionInput(OpenALSpatialAudio speaker, SpeakerSampleHistory history, SpeakerReflection path, int rate) {
        this.speaker = speaker;
        this.history = history;
        this.path = path;
        tap = new SpeakerReflectionTap(path, rate);
    }
}
