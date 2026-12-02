package com.zhongbai233.net_music_can_play_bili.link;

import static com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity.*;
import org.jspecify.annotations.Nullable;

/**
 * 部署清单。STEREO 是双声道试听室，PARK 的四个广播点共用完整混音。三个影院预设先引导银幕，
 * CINEMA 使用左右声道及低音炮，SURROUND 使用十二个 7.1.4 声位，AUDITORIUM 将环绕和顶部扩展为多排阵列。
 * 预设标识和音响槽号用于存档和网络同步，银幕单独占用所有音响之后的一位。
 */
public enum SpeakerPreset {
    STEREO("stereo", false, CH_L, CH_R),
    CINEMA("cinema", true, CH_L, CH_R, CH_LFE),
    SURROUND("surround", true, CH_L, CH_C, CH_R, CH_LFE, CH_LS, CH_RS, CH_LRS, CH_RRS, CH_LTF, CH_RTF, CH_LTR, CH_RTR),
    AUDITORIUM("auditorium", true, CH_L, CH_C, CH_R, CH_LFE,
            CH_LS, CH_RS, CH_LS, CH_RS, CH_LS, CH_RS, CH_LS, CH_RS,
            CH_LRS, CH_RRS, CH_LRS, CH_RRS, CH_LTF, CH_RTF, CH_LTF, CH_RTF, CH_LTR, CH_RTR, CH_LTR, CH_RTR),
    PARK("park", false, CH_FULL_MIX, CH_FULL_MIX, CH_FULL_MIX, CH_FULL_MIX);

    /** 稳定的存档标识，也是翻译键的后缀。 */
    public final String id;
    /** 影院需要与当前音源绑定的视频投影仪。 */
    public final boolean hasScreen;
    /** 每步应写入音响的声道，与方块坐标无关。 */
    private final int[] channels;

    /** 按玩家的搭建顺序保存各声道。 */
    SpeakerPreset(String id, boolean hasScreen, int... channels) {
        this.id = id;
        this.hasScreen = hasScreen;
        this.channels = channels;
    }

    public boolean supportsSeatCalibration() {
        return this == SURROUND || this == AUDITORIUM;
    }

    public int size() {
        return channels.length;
    }
    public int channel(int slot) {
        return channels[slot];
    }
    public int fullMask() {
        return ((1 << size()) - 1) | screenBit();
    }

    public int screenBit() {
        return hasScreen ? 1 << size() : 0;
    }

    /** 同声道的阵列编号，从靠前的排或后墙外侧开始。 */
    public int occurrence(int slot) {
        int result = 1;
        for (int i = 0; i < slot; i++)
            if (channels[i] == channels[slot]) result++;
        return result;
    }

    public int copies(int slot) {
        int result = 0;
        for (int channel : channels)
            if (channel == channels[slot]) result++;
        return result;
    }

    /** 返回最靠前的空位，全部就绪时返回清单长度。 */
    public int next(int mask) {
        return Integer.numberOfTrailingZeros(~(mask & ((1 << size()) - 1)));
    }

    /** 读取稳定标识，未知版本的预设不会被替换为其他声道清单。 */
    public static @Nullable SpeakerPreset byId(String id) {
        for (SpeakerPreset preset : values())
            if (preset.id.equals(id))
                return preset;
        return null;
    }
}
