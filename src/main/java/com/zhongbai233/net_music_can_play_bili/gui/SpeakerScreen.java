package com.zhongbai233.net_music_can_play_bili.gui;

import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.client.audio.ClientAudioOutputRegistry;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerConfigPacket;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

/** 一只实体音响的声位分配、全节目单声道和试听。关闭面板时提交编辑。 */
public class SpeakerScreen extends BlackGoldScreen {
    private int channelIndex = SpeakerBlockEntity.CH_NONE;
    private float volume = 1;
    private boolean autoMixJoc, loaded, advanced;
    private final SpeakerRoomLayout layout = new SpeakerRoomLayout();
    private SpeakerRoomWidget room;
    private BlackGoldButton mono, ceiling, fusion, test;
    private SoundInstance audition;

    public SpeakerScreen(BlockPos pos) {
        super(Component.translatable("gui.net_music_can_play_bili.speaker"), pos);
    }

    @Override
    protected int boxH() {
        return Math.min(294, height - 4);
    }

    @Override
    protected void buildWidgets() {
        var speaker = speaker();
        if (speaker == null) return;
        if (!loaded) {
            channelIndex = speaker.getChannelIndex();
            volume = speaker.getVolume();
            autoMixJoc = speaker.isAutoMixJoc();
            loaded = true;
        }
        int x = boxX() + 10, y = boxY() + HEADER_H + 4;
        int[] counts = ClientAudioOutputRegistry.speakerChannelCounts(speaker.getLinkedTurntablePos(), blockPos);
        room = addRenderableWidget(new SpeakerRoomWidget(x, y, 205, boxH() - 102, layout, advanced, channelIndex, counts, this::select));
        int side = x + 212;
        test = addRenderableWidget(new BlackGoldButton(side, y, 88, 18, text("test"), b -> playAudition(), GOLD) {
            @Override
            public void playDownSound(SoundManager sounds) {
                // 普通按钮的居中点击声会掩盖测试音的方向。
            }
        });
        mono = button(side, y + 20, 88, "mono", () -> select(SpeakerBlockEntity.CH_FULL_MIX));
        button(side, y + 40, 88, "clear", () -> select(SpeakerBlockEntity.CH_NONE));
        if (advanced) {
            button(side, y + 60, 88, "overhead", room::overheadView);
            button(side, y + 80, 88, "reset_view", room::resetView);
            ceiling = button(side, y + 100, 88, "ceiling", () -> ceiling.setMessage(text(room.toggleCeiling() ? "all" : "ceiling")));
        }
        int bottom = boxY() + boxH();
        addConfigSlider(x + 38, bottom - 47, 0, 2, volume, v -> {
            if (Float.isFinite(v)) volume = Math.clamp(v, 0, 2);
            refresh();
        });
        fusion = button(x, bottom - 23, 207, "fusion_off", () -> {
            autoMixJoc = !autoMixJoc;
            refresh();
        });
        button(side, bottom - 23, 88, advanced ? "basic" : "advanced", () -> {
            advanced = !advanced;
            rebuildWidgets();
        });
        refresh();
    }

    private BlackGoldButton button(int x, int y, int width, String key, Runnable action) {
        return addRenderableWidget(new BlackGoldButton(x, y, width, 18, text(key), b -> action.run(), GOLD));
    }

    private static Component text(String key) {
        return Component.translatable("gui.net_music_can_play_bili.speaker." + key);
    }

    private void select(int channel) {
        if (channel != channelIndex) stopAudition();
        channelIndex = channel;
        room.setSelected(channel);
        refresh();
    }

    private void refresh() {
        mono.setMessage(text(channelIndex == SpeakerBlockEntity.CH_FULL_MIX ? "mono_on" : "mono"));
        boolean subwoofer = channelIndex == SpeakerBlockEntity.CH_LFE;
        fusion.active = channelIndex >= 0 && !subwoofer;
        fusion.setMessage(text(subwoofer ? "bass_only" : autoMixJoc ? "fusion_on" : "fusion_off"));
        test.active = channelIndex != SpeakerBlockEntity.CH_NONE && volume > 0;
    }

    private void playAudition() {
        stopAudition();
        audition = layout.testSound(channelIndex, volume);
        if (audition != null) minecraft.getSoundManager().play(audition);
    }

    private void stopAudition() {
        if (audition != null) {
            minecraft.getSoundManager().stop(audition);
            audition = null;
        }
    }

    @Override
    public void removed() {
        stopAudition();
        super.removed();
    }

    private SpeakerBlockEntity speaker() {
        return minecraft.level != null && minecraft.level.getBlockEntity(blockPos) instanceof SpeakerBlockEntity be ? be : null;
    }

    @Override
    protected void onSave() {
        var be = speaker();
        if (be != null && loaded && minecraft.getConnection() != null
                && (channelIndex != be.getChannelIndex() || volume != be.getVolume() || autoMixJoc != be.isAutoMixJoc())) {
            minecraft.getConnection().send(new SpeakerConfigPacket(blockPos, channelIndex, volume, autoMixJoc));
        }
    }

    @Override
    protected void drawContent(GuiGraphicsExtractor g, int bx, int by, int mx, int my) {
        int bottom = by + boxH();
        g.text(font, SpeakerRoomWidget.label(channelIndex), bx + 12, bottom - 64, channelIndex == SpeakerBlockEntity.CH_NONE ? TEXT_SECONDARY : GOLD);
        var be = speaker();
        if (be != null) {
            BlockPos source = be.getLinkedTurntablePos();
            Component link = source == null ? text("unlinked") : Component.translatable(
                    "gui.net_music_can_play_bili.speaker.linked", source.getX(), source.getY(), source.getZ());
            g.text(font, link, bx + BOX_W - 11 - font.width(link), bottom - 64, TEXT_DIM);
        }
        if (advanced && room != null && channelIndex >= SpeakerBlockEntity.CH_LTF && room.getHeight() >= 155) {
            int side = bx + 222;
            int floor = room.getBottom() - 5;
            g.horizontalLine(side + 2, side + 82, floor, TEXT_DIM);
            g.horizontalLine(side + 2, side + 82, floor - 23, TEXT_DIM);
            int cabinetX = side + (channelIndex <= SpeakerBlockEntity.CH_RTF ? 24 : 64);
            g.fill(cabinetX - 3, floor - 22, cabinetX + 4, floor - 17, GOLD);
            for (int y = floor - 16; y < floor; y += 4) g.fill(cabinetX, y, cabinetX + 1, y + 2, TEXT_DIM);
            g.fill(side + 42, floor - 10, side + 47, floor - 5, TEXT_PRIMARY);
            g.verticalLine(side + 44, floor - 4, floor, TEXT_SECONDARY);
        }
        g.text(font, text("volume"), bx + 10, bottom - 41, TEXT_SECONDARY);
        if (be != null && be.getCalibrationDb() != 0) {
            var trim = SpeakerCalibrationScreen.text("speaker_trim", SpeakerCalibrationScreen.db(be.getCalibrationDb()));
            g.text(font, trim, bx + BOX_W - 11 - font.width(trim), bottom - 41, GOLD);
        }
        if (!advanced && room != null) {
            int y = room.getY() + 65;
            for (var line : font.split(text("hint"), 86)) {
                if (y + font.lineHeight > room.getBottom()) break;
                g.text(font, line, bx + 223, y, TEXT_SECONDARY);
                y += font.lineHeight + 2;
            }
        }
    }
}
