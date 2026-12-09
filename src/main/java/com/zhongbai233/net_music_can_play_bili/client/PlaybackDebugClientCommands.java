package com.zhongbai233.net_music_can_play_bili.client;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.zhongbai233.net_music_can_play_bili.client.debug.PlaybackDebugMode;
import com.zhongbai233.net_music_can_play_bili.client.debug.PlaybackRangeDebugRenderer;
import com.zhongbai233.net_music_can_play_bili.client.debug.VideoPlaybackDebugRenderer;

import java.util.Locale;
import java.util.List;
import java.util.function.Function;
import java.util.function.IntSupplier;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

import static com.zhongbai233.net_music_can_play_bili.client.NetMusicClientCommands.feedback;
import static net.minecraft.commands.Commands.literal;

/** 音频与视频的调试范围、HUD 和即时诊断。 */
final class PlaybackDebugClientCommands {
    private PlaybackDebugClientCommands() {}

    static LiteralArgumentBuilder<CommandSourceStack> tree() {
        var audio = modes("audio", PlaybackDebugClientCommands::toggleAudioDebug,
                PlaybackDebugClientCommands::setAudioDebug, PlaybackDebugClientCommands::setAudioDebugMode,
                PlaybackDebugClientCommands::showAudioDebugStatus, PlaybackDebugClientCommands::dumpAudioDebugStatus).build();
        var video = modes("video", PlaybackDebugClientCommands::toggleVideoDebug,
                PlaybackDebugClientCommands::setVideoDebug, PlaybackDebugClientCommands::setVideoDebugMode,
                PlaybackDebugClientCommands::showVideoDebugStatus, PlaybackDebugClientCommands::dumpVideoDebugStatus).build();
        var playback = modes("playback", PlaybackDebugClientCommands::togglePlaybackDebug,
                PlaybackDebugClientCommands::setPlaybackDebug, PlaybackDebugClientCommands::setPlaybackDebugMode,
                PlaybackDebugClientCommands::showPlaybackDebugStatus, PlaybackDebugClientCommands::dumpPlaybackDebugStatus);
        return literal("debug").then(audio).then(video).then(playback);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> modes(String name, IntSupplier toggle,
            Function<Boolean, Integer> enabled, Function<PlaybackDebugMode, Integer> mode,
            IntSupplier status, IntSupplier dump) {
        var node = literal(name).executes(ctx -> toggle.getAsInt())
                .then(literal("on").executes(ctx -> enabled.apply(true)))
                .then(literal("off").executes(ctx -> enabled.apply(false)))
                .then(literal("toggle").executes(ctx -> toggle.getAsInt()))
                .then(literal("status").executes(ctx -> status.getAsInt()))
                .then(literal("dump").executes(ctx -> dump.getAsInt()));
        for (var value : List.of(PlaybackDebugMode.UI, PlaybackDebugMode.RANGE, PlaybackDebugMode.BOTH))
            node.then(literal(value.name().toLowerCase(Locale.ROOT)).executes(ctx -> mode.apply(value)));
        return node;
    }


    private static int setPlaybackDebug(boolean enabled) {
        PlaybackRangeDebugRenderer.setEnabled(enabled);
        VideoPlaybackDebugRenderer.setEnabled(enabled);
        feedback(Component.literal("音频与视频调试已" + (enabled ? "开启" : "关闭")));
        return 1;
    }

    private static int setPlaybackDebugMode(PlaybackDebugMode mode) {
        PlaybackRangeDebugRenderer.setMode(mode);
        VideoPlaybackDebugRenderer.setMode(mode);
        feedback(Component.literal("音频与视频调试模式：" + mode.name()));
        return 1;
    }

    private static int togglePlaybackDebug() {
        return setPlaybackDebug(!(PlaybackRangeDebugRenderer.enabled()
                && VideoPlaybackDebugRenderer.enabled()));
    }

    private static int showPlaybackDebugStatus() {
        showAudioDebugStatus();
        showVideoDebugStatus();
        return 1;
    }

    private static int dumpPlaybackDebugStatus() {
        dumpAudioDebugStatus();
        dumpVideoDebugStatus();
        return 1;
    }

    private static int setAudioDebug(boolean enabled) {
        PlaybackRangeDebugRenderer.setEnabled(enabled);
        feedback(Component.literal("音频范围调试已" + (enabled ? "开启" : "关闭")));
        return 1;
    }

    private static int setAudioDebugMode(PlaybackDebugMode mode) {
        PlaybackRangeDebugRenderer.setMode(mode);
        feedback(Component.literal("音频调试模式：" + mode.name()));
        return 1;
    }

    private static int toggleAudioDebug() {
        return setAudioDebug(PlaybackRangeDebugRenderer.toggle());
    }

    private static int showAudioDebugStatus() {
        PlaybackRangeDebugRenderer.describe().stream().findFirst()
                .ifPresent(line -> feedback(Component.literal(line)));
        return 1;
    }

    private static int dumpAudioDebugStatus() {
        PlaybackRangeDebugRenderer.describe().forEach(line -> feedback(Component.literal(line)));
        return 1;
    }

    private static int setVideoDebug(boolean enabled) {
        VideoPlaybackDebugRenderer.setEnabled(enabled);
        feedback(Component.literal("视频视锥与解码调试已" + (enabled ? "开启" : "关闭")));
        return 1;
    }

    private static int setVideoDebugMode(PlaybackDebugMode mode) {
        VideoPlaybackDebugRenderer.setMode(mode);
        feedback(Component.literal("视频调试模式：" + mode.name()));
        return 1;
    }

    private static int toggleVideoDebug() {
        return setVideoDebug(VideoPlaybackDebugRenderer.toggle());
    }

    private static int showVideoDebugStatus() {
        VideoPlaybackDebugRenderer.describe().stream().findFirst()
                .ifPresent(line -> feedback(Component.literal(line)));
        return 1;
    }

    private static int dumpVideoDebugStatus() {
        VideoPlaybackDebugRenderer.describe().forEach(line -> feedback(Component.literal(line)));
        return 1;
    }
}
