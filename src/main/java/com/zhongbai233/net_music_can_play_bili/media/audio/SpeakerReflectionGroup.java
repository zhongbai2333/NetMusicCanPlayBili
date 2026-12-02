package com.zhongbai233.net_music_can_play_bili.media.audio;

import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerReflection;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerReflectionSend;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 在同一节目时钟上先叠加每条路径的湿声，再由一个原生声源处理到耳方向。 */
final class SpeakerReflectionGroup {
    private final List<SpeakerReflectionInput> inputs = new ArrayList<>();
    private final int rate;
    private final float[] scratch = new float[256];
    private SpeakerReflection anchor;
    private SpeakerReflectionVoice<SpeakerReflection> voice;
    private boolean staged;

    SpeakerReflectionGroup(int rate) {
        this.rate = rate;
    }

    void stage(OpenALSpatialAudio speaker, SpeakerSampleHistory history, SpeakerReflectionSend send, float gain, long offset) {
        anchor = send.anchor();
        staged = true;
        SpeakerReflectionInput input = null;
        for (var existing : inputs) {
            if (existing.speaker == speaker && existing.history == history && existing.path.sameRoute(send.path())) {
                input = existing;
                break;
            }
        }
        long next = voice == null ? -1 : voice.nextSample();
        if (input == null) {
            input = new SpeakerReflectionInput(speaker, history, send.path(), rate);
            inputs.add(input);
        }
        input.staged = true;
        input.retireAt = -1;
        input.path = send.path();
        input.tap.move(send.path(), gain, offset, next);
    }

    boolean pump(OpenALSpatialAudio clock, long sample, boolean playing) {
        if (voice != null && voice.closed()) voice = null;
        if (inputs.removeIf(input -> !input.speaker.usesReflectionHistory(input.history)) && voice != null) voice.realign();
        if (inputs.isEmpty()) return false;
        if (voice == null && staged && playing) voice = SpeakerReflectionVoice.acquire(clock, anchor, rate);
        if (voice == null) return false;
        long next = voice.nextSample();
        if (staged) {
            voice.follow(anchor);
            for (var input : inputs) {
                if (!input.staged && input.retireAt < 0) {
                    input.tap.move(input.path, 0, input.speaker.reflectionSampleOffset(), next);
                    input.retireAt = Math.max(sample, next) + rate / 20;
                }
            }
        }
        inputs.removeIf(input -> input.retireAt >= 0 && sample >= input.retireAt);
        if (inputs.isEmpty() || !voice.pump(null, this, 1, staged, playing, sample)) return false;
        for (var input : inputs) {
            if (input.staged && voice.audible()) input.speaker.markSharedReflection(input.path);
            input.staged = false;
        }
        staged = false;
        return true;
    }

    void align(long sample) {
        for (var input : inputs) input.tap.align(sample);
    }

    long limit(long next) {
        long end = 0;
        for (var input : inputs) end = Math.max(end, input.tap.limit(input.history, next));
        return end;
    }

    void render(long next, float[] output) {
        if (inputs.size() == 1) {
            var input = inputs.getFirst();
            input.tap.render(input.history, next, output);
            return;
        }
        Arrays.fill(output, 0);
        for (var input : inputs) {
            input.tap.render(input.history, next, scratch);
            for (int i = 0; i < output.length; i++) output[i] += scratch[i];
        }
    }

    boolean audible() {
        return voice != null && voice.audible();
    }

    void close() {
        if (voice != null) SpeakerReflectionVoice.release(voice);
        inputs.clear();
    }
}
