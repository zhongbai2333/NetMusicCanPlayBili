package com.zhongbai233.net_music_can_play_bili.media.audio;

import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerRoomResponse;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.EXTEfx;
import org.lwjgl.openal.EXTFloat32;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** 听者的共享晚期混响。各实体音箱把自己的已混声道送进同一个设备效果槽。 */
public final class SpeakerReverbBus {
    /** OpenAL Soft 卷积扩展的效果类型，LWJGL 尚未提供对应常量。 */
    private static final int AL_EFFECT_CONVOLUTION_SOFT = 0xA000;
    /** 多个音频线程可能同时在两个共享槽间反向切换，统一双槽锁的入口。 */
    private static final Object REPLACE_LOCK = new Object();
    private record Send(int source, int level, int index) {}
    private final Map<OpenALSpatialAudio, Send> sends = new HashMap<>();
    private SpeakerRoomResponse desired = SpeakerRoomResponse.OPEN;
    private SpeakerRoomResponse applied;
    private final int sendIndex;
    private final boolean convolution;
    private Vec3 pan = Vec3.ZERO, appliedPan;
    private long context;
    private int maxSends;
    private int effect, slot, filter;
    private int impulseBuffer;
    private float[] impulse, appliedImpulse;
    private boolean unavailable;

    public SpeakerReverbBus() { this(0); }

    /** 本地尾音占用发送 0，相邻房间使用设备支持的第二路发送。 */
    public SpeakerReverbBus(int sendIndex) { this(sendIndex, false); }

    private SpeakerReverbBus(int sendIndex, boolean convolution) {
        this.sendIndex = sendIndex;
        this.convolution = convolution;
    }

    /** 卷积效果槽可以接收多个音箱各自的晚期混响发送。 */
    public static SpeakerReverbBus convolution() { return new SpeakerReverbBus(0, true); }

    /** 仅在当前设备能播放浮点卷积脉冲时准备模型。 */
    public static boolean supportsConvolution() {
        return MinecraftOpenAlContext.ensure("speaker convolution capability") && hasConvolution();
    }

    private static boolean hasConvolution() {
        return AL.getCapabilities().ALC_EXT_EFX && AL.getCapabilities().AL_EXT_FLOAT32
                && (AL10.alIsExtensionPresent("AL_SOFT_convolution_effect")
                || AL10.alIsExtensionPresent("AL_SOFTX_convolution_effect"));
    }

    /** 接收后台已合成的 48 kHz 双声道脉冲，下一次混音更新在当前设备装载。 */
    public synchronized void updateImpulse(float[] stereo) { impulse = stereo; }

    /** 返回当前设备已绑定到该槽的音箱数。 */
    public synchronized int sendCount() { return sends.size(); }

    public synchronized boolean hasSend() { return !sends.isEmpty(); }

    /** 淡入淡出时同一音箱可同时出现在两个槽中，状态统计按音箱去重。 */
    public synchronized void collectSpeakers(Set<OpenALSpatialAudio> speakers) { speakers.addAll(sends.keySet()); }

    /** EAX 的声像采用听者坐标，正 X 在右、正 Y 在上、正 Z 在前。 */
    public synchronized void setPan(Vec3 direction) {
        if (pan.distanceToSqr(direction) > 1e-6) pan = direction;
    }

    public synchronized void update(SpeakerRoomResponse response) {
        desired = response;
        if (response.gain() == 0 && slot != 0) clear();
    }

    /** 只登记本模组的实体音源，设备不支持当前效果时由调用方回退。 */
    synchronized boolean bind(OpenALSpatialAudio owner, int source, float sendGain) {
        return bind(owner, source, sendGain, sendIndex);
    }

    /** 卷积过渡可借用另一条发送，普通 EAX 发送沿用固定索引。 */
    synchronized boolean bind(OpenALSpatialAudio owner, int source, float sendGain, int index) {
        if ((convolution ? impulse == null : desired.gain() <= 0)
                || !MinecraftOpenAlContext.ensure("speaker room send")) return false;
        long current = ALC10.alcGetCurrentContext();
        if (context != current) {
            forget();
            context = current;
            maxSends = 0;
            if (AL.getCapabilities().ALC_EXT_EFX) {
                maxSends = ALC10.alcGetInteger(ALC10.alcGetContextsDevice(context), EXTEfx.ALC_MAX_AUXILIARY_SENDS);
            }
        }
        if (unavailable || index >= maxSends) return false;
        if (slot == 0 && !create()) return false;
        if (convolution) {
            if (impulse != appliedImpulse && !configureImpulse()) {
                clearNative();
                unavailable = true;
                return false;
            }
        } else if (!desired.equals(applied) || !pan.equals(appliedPan)) {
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
        if (previous == null || previous.source() != source || previous.level() != gain || previous.index() != index) {
            EXTEfx.alFilterf(filter, EXTEfx.AL_LOWPASS_GAIN, gain / 128f);
            AL11.alSource3i(source, EXTEfx.AL_AUXILIARY_SEND_FILTER, slot, index, filter);
            if (AL10.alGetError() != AL10.AL_NO_ERROR) return false;
            if (previous != null && previous.index() != index) disconnect(previous);
            sends.put(owner, new Send(source, gain, index));
        }
        return true;
    }

    private boolean create() {
        if (convolution && !hasConvolution()) {
            unavailable = true;
            return false;
        }
        OpenALSpatialAudio.clearAlErrors();
        effect = EXTEfx.alGenEffects();
        EXTEfx.alEffecti(effect, EXTEfx.AL_EFFECT_TYPE, convolution ? AL_EFFECT_CONVOLUTION_SOFT : EXTEfx.AL_EFFECT_EAXREVERB);
        slot = EXTEfx.alGenAuxiliaryEffectSlots();
        filter = EXTEfx.alGenFilters();
        EXTEfx.alFilteri(filter, EXTEfx.AL_FILTER_TYPE, EXTEfx.AL_FILTER_LOWPASS);
        EXTEfx.alAuxiliaryEffectSloti(slot, EXTEfx.AL_EFFECTSLOT_AUXILIARY_SEND_AUTO, AL10.AL_FALSE);
        if (convolution) EXTEfx.alAuxiliaryEffectSloti(slot, EXTEfx.AL_EFFECTSLOT_EFFECT, effect);
        if (AL10.alGetError() == AL10.AL_NO_ERROR && effect != 0 && slot != 0 && filter != 0) return true;
        release();
        unavailable = true;
        return false;
    }

    private boolean configureImpulse() {
        OpenALSpatialAudio.clearAlErrors();
        int buffer = AL10.alGenBuffers();
        AL10.alBufferData(buffer, EXTFloat32.AL_FORMAT_STEREO_FLOAT32, impulse, 48_000);
        if (AL10.alGetError() == AL10.AL_NO_ERROR) {
            EXTEfx.alAuxiliaryEffectSloti(slot, AL10.AL_BUFFER, buffer);
            if (AL10.alGetError() == AL10.AL_NO_ERROR) {
                if (impulseBuffer != 0) AL10.alDeleteBuffers(impulseBuffer);
                impulseBuffer = buffer;
                appliedImpulse = impulse;
                return true;
            }
        }
        if (buffer != 0) AL10.alDeleteBuffers(buffer);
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
        removeSend(owner, false);
    }

    /** 先绑定新槽再退休旧发送，确保分组切换与旧槽清理互斥。 */
    static boolean replace(SpeakerReverbBus previous, SpeakerReverbBus next, OpenALSpatialAudio owner,
            int source, float gain) {
        synchronized (REPLACE_LOCK) {
            synchronized (previous) {
                if (!next.bind(owner, source, gain)) return false;
                previous.removeSend(owner, true);
                return true;
            }
        }
    }

    private void removeSend(OpenALSpatialAudio owner, boolean replaced) {
        var send = sends.remove(owner);
        if (send == null) return;
        if (ownsContext()) {
            if (!replaced) disconnect(send);
            if (sends.isEmpty()) release();
        }
    }

    synchronized long tailNanos() {
        if (convolution) return appliedImpulse == null ? 0 : appliedImpulse.length * 1_000_000_000L / 96_000;
        return (long) ((desired.predelay() + Math.max(desired.midSeconds(),
                Math.max(desired.lowSeconds(), desired.highSeconds()))) * 1_000_000_000L);
    }

    /** 显式关闭或换世界时立即撤掉整间房的历史，避免上一个世界的尾音漏到新世界。 */
    public synchronized void clear() {
        if (slot != 0 && ownsContext()) clearNative();
        forget();
        desired = SpeakerRoomResponse.OPEN;
        impulse = null;
    }

    private void clearNative() {
        for (var send : sends.values()) disconnect(send);
        release();
        sends.clear();
    }

    private void disconnect(Send send) {
        if (AL10.alIsSource(send.source()))
            AL11.alSource3i(send.source(), EXTEfx.AL_AUXILIARY_SEND_FILTER, EXTEfx.AL_EFFECTSLOT_NULL, send.index(), EXTEfx.AL_FILTER_NULL);
    }

    private boolean ownsContext() {
        return MinecraftOpenAlContext.ensure("speaker room release") && ALC10.alcGetCurrentContext() == context;
    }

    private void release() {
        if (slot != 0) EXTEfx.alDeleteAuxiliaryEffectSlots(slot);
        if (impulseBuffer != 0) AL10.alDeleteBuffers(impulseBuffer);
        if (effect != 0) EXTEfx.alDeleteEffects(effect);
        if (filter != 0) EXTEfx.alDeleteFilters(filter);
        resetHandles();
    }

    private void resetHandles() {
        slot = effect = filter = impulseBuffer = 0;
        appliedImpulse = null;
        applied = null;
        appliedPan = null;
    }

    private void forget() {
        sends.clear();
        resetHandles();
        unavailable = false;
    }
}
