package com.zhongbai233.net_music_can_play_bili.server;

import com.zhongbai233.net_music_can_play_bili.link.AudioPlaybackIndexSavedData.EndpointEntry;
import com.zhongbai233.net_music_can_play_bili.link.SpeakerPreset;
import com.zhongbai233.net_music_can_play_bili.media.sync.PlaybackSourceId;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

/** 一位玩家正在维护的布置。每个槽记住具体音响，拆掉任意一台只会空出受影响的声位。 */
final class SpeakerDeployment {
    /** 原音源所在维度。 */
    final Identifier dimension;
    /** 开启配置页的方块位置。 */
    final BlockPos source;
    /** 原音源身份，用于识别同坐标的替换设备。 */
    final PlaybackSourceId sourceId;
    /** 本次选用的清单。 */
    final SpeakerPreset preset;
    /** 已经匹配的端点身份，允许中间出现空缺。 */
    private final UUID[] assigned;
    /** 服务端持久索引中存在与该音源绑定的视频投影仪。 */
    boolean screenReady;
    /** 最近核对的索引代数，只在当前服务端进程有效。 */
    long checkedRevision = -1;
    /** 最近推送的位图，重连时重新发送。 */
    int sentMask = -1;
    /** 玩家选择保留指导后，这套预设的日常补位只显示侧栏。 */
    boolean guidanceKept;

    /** 初次启动时按已有音响填充空清单。 */
    SpeakerDeployment(Identifier dimension, BlockPos source, PlaybackSourceId sourceId, SpeakerPreset preset) {
        this.dimension = dimension;
        this.source = source.immutable();
        this.sourceId = sourceId;
        this.preset = preset;
        assigned = new UUID[preset.size()];
    }

    /** 当前就绪位图，保留空位后方的已完成步骤。 */
    int mask() {
        int mask = screenReady ? preset.screenBit() : 0;
        for (int i = 0; i < assigned.length; i++)
            if (assigned[i] != null)
                mask |= 1 << i;
        return mask;
    }

    /** 优先保留仍有效的音响，再用同一音源同一声道的其余设备补空位。返回是否需要写回存档。 */
    boolean reconcile(Collection<EndpointEntry> endpoints) {
        var available = new HashMap<UUID, EndpointEntry>();
        for (var endpoint : endpoints) {
            if (endpoint.sourcePos() == source.asLong() && sourceId.toString().equals(endpoint.sourceId()))
                available.put(endpoint.endpointId(), endpoint);
        }
        var before = assigned.clone();
        for (int i = 0; i < assigned.length; i++) {
            var held = available.get(assigned[i]);
            if (held != null && held.channelIndex() == preset.channel(i))
                available.remove(assigned[i]);
            else
                assigned[i] = null;
        }
        for (int i = 0; i < assigned.length; i++) {
            if (assigned[i] != null)
                continue;
            int channel = preset.channel(i);
            UUID match = available.values()
                                 .stream()
                                 .filter(e -> e.channelIndex() == channel)
                                 .map(EndpointEntry::endpointId)
                                 .min(UUID::compareTo)
                                 .orElse(null);
            if (match != null) {
                assigned[i] = match;
                available.remove(match);
            }
        }
        return !Arrays.equals(before, assigned);
    }

    /** 保存音源与槽位配对，服务器重启后重新向端点索引核对。 */
    CompoundTag save() {
        var tag = new CompoundTag();
        tag.putString("dimension", dimension.toString());
        tag.putLong("source", source.asLong());
        tag.putString("id", sourceId.toString());
        tag.putString("preset", preset.id);
        tag.putBoolean("guidanceKept", guidanceKept);
        for (int i = 0; i < assigned.length; i++) {
            if (assigned[i] != null)
                tag.putString("slot" + i, assigned[i].toString());
        }
        return tag;
    }

    /** 容忍旧档或损坏的单个槽位；无有效音源或预设时放弃该引导。 */
    static @Nullable SpeakerDeployment load(CompoundTag tag) {
        var dimension = Identifier.tryParse(tag.getStringOr("dimension", ""));
        var id = PlaybackSourceId.parse(tag.getStringOr("id", "")).orElse(null);
        var preset = SpeakerPreset.byId(tag.getStringOr("preset", ""));
        if (dimension == null || id == null || preset == null || tag.getLong("source").isEmpty())
            return null;
        var result = new SpeakerDeployment(dimension, BlockPos.of(tag.getLongOr("source", 0)), id, preset);
        result.guidanceKept = tag.getBooleanOr("guidanceKept", false);
        for (int i = 0; i < preset.size(); i++) {
            String slot = tag.getStringOr("slot" + i, "");
            if (!slot.isEmpty())
                result.assigned[i] = PlaybackSourceId.parse(slot).map(PlaybackSourceId::value).orElse(null);
        }
        return result;
    }
}
