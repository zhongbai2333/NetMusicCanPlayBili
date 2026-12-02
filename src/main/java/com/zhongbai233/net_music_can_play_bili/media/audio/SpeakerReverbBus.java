package com.zhongbai233.net_music_can_play_bili.media.audio;

import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerRoomResponse;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.EXTEfx;

import java.util.HashMap;
import java.util.Map;

/** 听者的共享晚期混响。各实体音箱把自己的已混声道送进同一个设备效果槽。 */
public final class SpeakerReverbBus {
    private record Send(int source, int level) {}
    private final Map<OpenALSpatialAudio, Send> sends = new HashMap<>();
    private SpeakerRoomResponse desired = SpeakerRoomResponse.OPEN;
    private SpeakerRoomResponse applied;
    private final int sendIndex;
    private Vec3 pan = Vec3.ZERO, appliedPan;
    private long context;
    private int effect, slot, filter;
    private boolean unavailable;

    public SpeakerReverbBus() { this(0); }

    /** 本地尾音占用发送 0，相邻房间使用设备支持的第二路发送。 */
    public SpeakerReverbBus(int sendIndex) { this.sendIndex = sendIndex; }

    /** EAX 的声像采用听者坐标，正 X 在右、正 Y 在上、正 Z 在前。 */
    public synchronized void setPan(Vec3 direction) {
        if (pan.distanceToSqr(direction) > 1e-6) pan = direction;
    }

    public synchronized void update(SpeakerRoomResponse response) {
        desired = response;
        if (response.gain() == 0 && slot != 0) clear();
    }

    /** 只登记本模组的实体音源，设备不支持 EAX 混响时由调用方继续输出原有音频。 */
    synchronized boolean bind(OpenALSpatialAudio owner, int source, float sendGain) {
        if (desired.gain() <= 0 || !MinecraftOpenAlContext.ensure("speaker room send")) return false;
        long current = ALC10.alcGetCurrentContext();
        if (context != current) {
            forget();
            context = current;
        }
        if (unavailable) return false;
        if (slot == 0 && !create()) return false;
        if (!desired.equals(applied) || !pan.equals(appliedPan)) {
            OpenALSpatialAudio.clearAlErrors();
            if (!desired.equals(applied)) configure();
            if (!pan.equals(appliedPan)) EXTEfx.alEffectfv(effect, EXTEfx.AL_EAXREVERB_LATE_REVERB_PAN,
                    new float[]{(float) pan.x, (float) pan.y, (float) pan.z});
            EXTEfx.alAuxiliaryEffectSloti(slot, EXTEfx.AL_EFFECTSLOT_EFFECT, effect);
            if (AL10.alGetError() != AL10.AL_NO_ERROR) {
                clear();
                unavailable = true;
                return false;
            }
            applied = desired;
            appliedPan = pan;
        }
        int gain = Math.round(128 * Math.clamp(sendGain, 0, 1));
        var previous = sends.get(owner);
        if (previous == null || previous.source() != source || previous.level() != gain) {
            EXTEfx.alFilterf(filter, EXTEfx.AL_LOWPASS_GAIN, gain / 128f);
            AL11.alSource3i(source, EXTEfx.AL_AUXILIARY_SEND_FILTER, slot, sendIndex, filter);
            if (AL10.alGetError() != AL10.AL_NO_ERROR) return false;
            sends.put(owner, new Send(source, gain));
        }
        return true;
    }

    private boolean create() {
        if (!AL.getCapabilities().ALC_EXT_EFX || sendIndex >= ALC10.alcGetInteger(
                ALC10.alcGetContextsDevice(context), EXTEfx.ALC_MAX_AUXILIARY_SENDS)) {
            unavailable = true;
            return false;
        }
        OpenALSpatialAudio.clearAlErrors();
        effect = EXTEfx.alGenEffects();
        EXTEfx.alEffecti(effect, EXTEfx.AL_EFFECT_TYPE, EXTEfx.AL_EFFECT_EAXREVERB);
        slot = EXTEfx.alGenAuxiliaryEffectSlots();
        filter = EXTEfx.alGenFilters();
        EXTEfx.alFilteri(filter, EXTEfx.AL_FILTER_TYPE, EXTEfx.AL_FILTER_LOWPASS);
        EXTEfx.alAuxiliaryEffectSloti(slot, EXTEfx.AL_EFFECTSLOT_AUXILIARY_SEND_AUTO, AL10.AL_FALSE);
        if (AL10.alGetError() == AL10.AL_NO_ERROR && effect != 0 && slot != 0 && filter != 0) return true;
        release();
        unavailable = true;
        return false;
    }

    private void configure() {
        EXTEfx.alEffectf(effect, EXTEfx.AL_EAXREVERB_GAIN, desired.gain());
        EXTEfx.alEffectf(effect, EXTEfx.AL_EAXREVERB_DECAY_TIME, desired.midSeconds());
        EXTEfx.alEffectf(effect, EXTEfx.AL_EAXREVERB_DECAY_LFRATIO, Math.clamp(desired.lowSeconds() / desired.midSeconds(), .1f, 2f));
        EXTEfx.alEffectf(effect, EXTEfx.AL_EAXREVERB_DECAY_HFRATIO, Math.clamp(desired.highSeconds() / desired.midSeconds(), .1f, 2f));
        EXTEfx.alEffecti(effect, EXTEfx.AL_EAXREVERB_DECAY_HFLIMIT, AL10.AL_FALSE);
        EXTEfx.alEffectf(effect, EXTEfx.AL_EAXREVERB_REFLECTIONS_GAIN, 0);
        EXTEfx.alEffectf(effect, EXTEfx.AL_EAXREVERB_REFLECTIONS_DELAY, 0);
        EXTEfx.alEffectf(effect, EXTEfx.AL_EAXREVERB_LATE_REVERB_DELAY, desired.predelay());
    }

    synchronized void detach(OpenALSpatialAudio owner) {
        var send = sends.remove(owner);
        if (send == null) return;
        if (ownsContext()) {
            disconnect(send.source());
            if (sends.isEmpty()) release();
        }
    }

    synchronized long tailNanos() {
        return (long) ((desired.predelay() + Math.max(desired.midSeconds(),
                Math.max(desired.lowSeconds(), desired.highSeconds()))) * 1_000_000_000L);
    }

    /** 显式关闭或换世界时立即撤掉整间房的历史，避免上一个世界的尾音漏到新世界。 */
    public synchronized void clear() {
        if (slot != 0 && ownsContext()) {
            for (var send : sends.values()) disconnect(send.source());
            release();
        }
        forget();
        desired = SpeakerRoomResponse.OPEN;
    }

    private void disconnect(int source) {
        if (AL10.alIsSource(source))
            AL11.alSource3i(source, EXTEfx.AL_AUXILIARY_SEND_FILTER, EXTEfx.AL_EFFECTSLOT_NULL, sendIndex, EXTEfx.AL_FILTER_NULL);
    }

    private boolean ownsContext() {
        return MinecraftOpenAlContext.ensure("speaker room release") && ALC10.alcGetCurrentContext() == context;
    }

    private void release() {
        if (slot != 0) EXTEfx.alDeleteAuxiliaryEffectSlots(slot);
        if (effect != 0) EXTEfx.alDeleteEffects(effect);
        if (filter != 0) EXTEfx.alDeleteFilters(filter);
        slot = effect = filter = 0;
        applied = null;
        appliedPan = null;
    }

    private void forget() {
        sends.clear();
        slot = effect = filter = 0;
        applied = null;
        appliedPan = null;
        unavailable = false;
    }
}
