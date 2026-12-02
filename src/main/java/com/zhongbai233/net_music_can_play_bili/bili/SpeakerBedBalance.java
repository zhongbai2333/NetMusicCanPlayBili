package com.zhongbai233.net_music_can_play_bili.bili;

import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.media.audio.SeatCalibration;
import java.util.Arrays;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

/** 多只实体音箱播放同一份 PCM 时，在当前听音位置共享该声床的电平。 */
final class SpeakerBedBalance {
    private static final int CHANNELS = SpeakerBlockEntity.CH_COUNT;
    private final int[] groups = new int[CHANNELS];
    private final float[] sum = new float[CHANNELS + 2];
    private final float[] gain = new float[CHANNELS + 2];
    private int layout;
    private final Map<SpeakerAudioRelay, Float> crossoverOutputs = new HashMap<>();
    private final float[] strongest = new float[CHANNELS + 2];
    private boolean bassManaged;
    private float[] bass;

    void update(List<SpeakerAudioRelay> relays, int sourceChannels, float[] listener) {
        if (layout != sourceChannels) {
            for (int ch = 0; ch < CHANNELS; ch++) {
                if (SpeakerChannelMixer.synthesizesBass(ch, sourceChannels)) {
                    groups[ch] = CHANNELS;
                } else if (ch == SpeakerBlockEntity.CH_C && sourceChannels == 2) {
                    groups[ch] = CHANNELS + 1; // (L+R)/2 的波形独立于 L、R 和低通后的 LFE。
                } else {
                    groups[ch] = SpeakerChannelMixer.primarySourceChannel(ch, sourceChannels);
                }
            }
            layout = sourceChannels;
        }
        Arrays.fill(sum, 0);
        Arrays.fill(gain, 0);
        crossoverOutputs.clear();
        boolean main = false, sub = false;
        boolean requested = BiliConfig.speakerBassManagementEnabled
                && (sourceChannels == 1 || sourceChannels == 2 || sourceChannels == 6 || sourceChannels == 8);
        long now = System.nanoTime();
        for (SpeakerAudioRelay relay : relays) {
            int group = group(relay);
            if (group < 0) continue;
            float weight = relay.bedAudibility(listener, now);
            if (requested && weight > 0 && relay.isAudibleAt(listener)) {
                crossoverOutputs.put(relay, weight);
                if (relay.getChannelIndex() == SpeakerBlockEntity.CH_LFE) sub = true;
                else main = true;
            }
            sum[group] += weight;
            gain[group] = Math.max(gain[group], weight);
        }
        bassManaged = sub && main;
        // 同步发送的副本振幅相加。将总量限制到最强的一只，单只覆盖时自然恢复原电平。
        for (int i = 0; i < gain.length; i++) {
            strongest[i] = gain[i];
            gain[i] = SeatCalibration.arrayFactor(sum[i], gain[i]);
        }
    }

    boolean hasCrossover() { return bassManaged; }

    boolean manages(SpeakerAudioRelay relay) { return bassManaged && crossoverOutputs.containsKey(relay); }

    /** 从同一播放源实际交给主箱的 PCM 提取低音，包含对象混音与重复声床的阵列增益。 */
    void feed(List<SpeakerAudioRelay> outputs, float[][] mixes, int channelCount, int frames) {
        if (bassManaged) {
            for (var mix : mixes) if (mix != null) frames = Math.max(frames, mix.length);
            if (bass == null || bass.length != frames) bass = new float[frames];
            else Arrays.fill(bass, 0);
        }
        for (int i = 0; i < outputs.size(); i++) {
            var relay = outputs.get(i);
            if (mixes[i] == null || relay.getChannelIndex() == SpeakerBlockEntity.CH_LFE) continue;
            int group = group(relay);
            boolean managed = group >= 0 && strongest[group] > 0 && manages(relay);
            // 低频在单个总线上相加。同一节目声道的多只主箱按相对可闻度分摊，避免复制低音。
            float share = managed ? crossoverOutputs.get(relay) / strongest[group] : 0;
            relay.splitMain(mixes[i], bassManaged ? bass : null, managed, share);
        }
        for (int i = 0; i < outputs.size(); i++) {
            var relay = outputs.get(i);
            int channel = relay.getChannelIndex();
            if (mixes[i] != null) relay.feedMixed(mixes[i], channel, channelCount,
                    channel == SpeakerBlockEntity.CH_LFE && manages(relay) ? bass : null, gainFor(relay));
        }
    }

    float gainFor(SpeakerAudioRelay relay) {
        int group = group(relay);
        return layout == 0 || group < 0 ? 1 : gain[group];
    }

    private int group(SpeakerAudioRelay relay) {
        int ch = relay.getChannelIndex();
        return relay.isPhysicalSpeaker() && ch >= 0 && ch < CHANNELS ? groups[ch] : -1;
    }
}
