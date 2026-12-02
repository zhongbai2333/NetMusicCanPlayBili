package com.zhongbai233.net_music_can_play_bili.gui;

import com.zhongbai233.net_music_can_play_bili.NetMusicCanPlayBili;
import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** 声位图和本机试听共用的房间坐标。观众位于中央，面朝负 Z，右手指向正 X。 */
final class SpeakerRoomLayout {
    private final Vec3[] seats = {
            new Vec3(-0.89, 0.13, -0.82), new Vec3(0.89, 0.13, -0.82), new Vec3(0, 0.13, -0.97),
            new Vec3(0.55, 0.06, -0.67), new Vec3(-1.05, 0.15, 0.10), new Vec3(1.05, 0.15, 0.10),
            new Vec3(-0.76, 0.15, 0.92), new Vec3(0.76, 0.15, 0.92),
            new Vec3(-0.6, 0.95, -0.54), new Vec3(0.6, 0.95, -0.54),
            new Vec3(-0.6, 0.95, 0.57), new Vec3(0.6, 0.95, 0.57)
    };

    Vec3 seat(int channel) {
        return seats[channel];
    }

    /** 把声位换算为相对于听者双耳的方向。完整混音居中，未分配时静音。 */
    @Nullable SimpleSoundInstance testSound(int channel, float gain) {
        if (channel == SpeakerBlockEntity.CH_NONE || gain <= 0) return null;
        Vec3 direction = channel == SpeakerBlockEntity.CH_FULL_MIX ? Vec3.ZERO
                : seat(channel).subtract(0, seat(SpeakerBlockEntity.CH_C).y, 0).normalize();
        String sample = channel == SpeakerBlockEntity.CH_LFE ? "speaker_test_bass" : "speaker_test_noise";
        return new SimpleSoundInstance(Identifier.fromNamespaceAndPath(NetMusicCanPlayBili.MODID, sample),
                SoundSource.RECORDS, gain / 2, 1, SoundInstance.createUnseededRandom(), false, 0,
                SoundInstance.Attenuation.NONE, direction.x, direction.y, direction.z, true);
    }
}
