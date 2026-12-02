package com.zhongbai233.net_music_can_play_bili.gui;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;
import javax.sound.sampled.AudioFormat;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** 座位试听沿用音箱的单声道校验音，按音频采样而非游戏刻推迟起音。 */
final class SeatCalibrationTone extends SimpleSoundInstance {
    private final int delayMicros;

    SeatCalibrationTone(Identifier id, float volume, Vec3 pos, int delayMicros) {
        super(id, SoundSource.RECORDS, volume, 1, SoundInstance.createUnseededRandom(), false, 0,
                Attenuation.NONE, pos.x, pos.y, pos.z, false);
        this.delayMicros = delayMicros;
    }

    @Override public @Nullable WeighedSoundEvents resolve(SoundManager manager) {
        var event = super.resolve(manager);
        var clip = sound;
        if (clip != null && clip != SoundManager.EMPTY_SOUND && clip != SoundManager.INTENTIONALLY_EMPTY_SOUND)
            sound = new Sound(clip.getLocation(), clip.getVolume(), clip.getPitch(), clip.getWeight(), clip.getType(),
                    true, false, clip.getAttenuationDistance());
        return event;
    }

    @Override public CompletableFuture<AudioStream> getStream(SoundBufferLibrary library, Sound sound, boolean looping) {
        return library.getStream(sound.getPath(), false).thenApply(stream -> new AudioStream() {
            private int remaining = Math.round(delayMicros * (stream.getFormat().getSampleRate() / 1_000_000f))
                    * stream.getFormat().getFrameSize();
            @Override public AudioFormat getFormat() { return stream.getFormat(); }
            @Override public ByteBuffer read(int bytes) throws IOException {
                if (remaining == 0) return stream.read(bytes);
                int silence = Math.min(remaining, bytes);
                remaining -= silence;
                return ByteBuffer.allocateDirect(silence);
            }
            @Override public void close() throws IOException { stream.close(); }
        });
    }
}
