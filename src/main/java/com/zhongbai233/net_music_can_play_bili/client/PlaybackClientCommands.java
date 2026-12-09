package com.zhongbai233.net_music_can_play_bili.client;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.zhongbai233.net_music_can_play_bili.bili.BiliConfig;
import com.zhongbai233.net_music_can_play_bili.bili.BiliPlaybackDiagnostics;
import com.zhongbai233.net_music_can_play_bili.client.audio.ClientAudioOutputRegistry;
import com.zhongbai233.net_music_can_play_bili.client.renderer.video.VideoBillboardPreview;
import com.zhongbai233.net_music_can_play_bili.client.sync.ClientAiSubtitleRegistry;
import com.zhongbai233.net_music_can_play_bili.gui.VideoPlaceholderDebugScreen;
import net.minecraft.client.Minecraft;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

import static com.zhongbai233.net_music_can_play_bili.client.NetMusicClientCommands.feedback;
import static net.minecraft.commands.Commands.literal;
import static net.minecraft.commands.Commands.argument;

/** 播放状态、视频重试与 Dolby 对象音频设置。 */
final class PlaybackClientCommands {
    private PlaybackClientCommands() {}


    static LiteralArgumentBuilder<CommandSourceStack> videoCommands() {
        return literal("video")
                .then(literal("status").executes(PlaybackClientCommands::showVideoLifecycleStatus))
                .then(literal("placeholders").executes(PlaybackClientCommands::openVideoPlaceholderDebug))
                .then(literal("retry").executes(PlaybackClientCommands::retryFailedVideos));
    }

    static LiteralArgumentBuilder<CommandSourceStack> dolbyCommands() {
        return literal("dolby")
                .then(literal("joc")
                        .then(literal("on").executes(ctx -> setJoc(ctx, true)))
                        .then(literal("off").executes(ctx -> setJoc(ctx, false)))
                        .then(literal("toggle").executes(ctx -> setJoc(ctx, !BiliConfig.dolbyJocEnabled)))
                        .then(literal("status").executes(PlaybackClientCommands::showJocStatus)))
                .then(literal("objects")
                        .then(literal("status").executes(PlaybackClientCommands::showObjectLimit))
                        .then(argument("count", IntegerArgumentType.integer(0, 64))
                                .executes(ctx -> setObjectLimit(ctx,
                                        IntegerArgumentType.getInteger(ctx, "count")))));
    }

    private static int openVideoPlaceholderDebug(CommandContext<CommandSourceStack> ctx) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> minecraft.setScreen(new VideoPlaceholderDebugScreen()));
        feedback(Component.literal("已打开视频占位图调试界面"));
        return 1;
    }

    private static int retryFailedVideos(CommandContext<CommandSourceStack> ctx) {
        int retried = VideoBillboardPreview.retryAllNetworkFailures();
        feedback(Component.literal(retried > 0
                ? "已重试 " + retried + " 个网络失败的视频会话"
                : "当前没有可重试的网络失败视频"));
        return retried > 0 ? 1 : 0;
    }

    private static int showVideoLifecycleStatus(CommandContext<CommandSourceStack> ctx) {
        for (String line : ModernTurntableVideoClient.describeVideoLifecycle()) {
            feedback(Component.literal(line));
        }
        feedback(Component.literal(ClientAiSubtitleRegistry.describe()));
        return 1;
    }

    private static int setJoc(CommandContext<CommandSourceStack> ctx, boolean enabled) {
        BiliConfig.dolbyJocEnabled = enabled;
        BiliConfig.save();
        feedback(Component.literal(enabled ? "杜比 JOC 对象音频：已启用" : "杜比 JOC 对象音频：已关闭"));
        return 1;
    }

    private static int showJocStatus(CommandContext<CommandSourceStack> ctx) {
        feedback(Component.literal(BiliConfig.dolbyJocEnabled
                ? "杜比 JOC 对象音频：已启用"
                : "杜比 JOC 对象音频：已关闭"));
        return 1;
    }

    private static int setObjectLimit(CommandContext<CommandSourceStack> ctx, int count) {
        BiliConfig.dolbyMaxObjectSources = count;
        BiliConfig.save();
        feedback(Component.literal("Dolby JOC object source limit: " + BiliConfig.dolbyMaxObjectSources()));
        return 1;
    }

    private static int showObjectLimit(CommandContext<CommandSourceStack> ctx) {
        feedback(Component.literal("Dolby JOC object source limit: " + BiliConfig.dolbyMaxObjectSources()));
        return 1;
    }

    static int showSourceStatus(CommandContext<CommandSourceStack> ctx) {
        for (String line : ClientAudioOutputRegistry.describeActiveSources()) {
            feedback(Component.literal(line));
        }
        return 1;
    }

    static int showPlaybackStatus(CommandContext<CommandSourceStack> ctx) {
        for (String line : BiliPlaybackDiagnostics.describeCurrentPlayback()) {
            feedback(Component.literal(line));
        }
        return 1;
    }
}
