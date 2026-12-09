package com.zhongbai233.net_music_can_play_bili.client;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

import static com.zhongbai233.net_music_can_play_bili.client.NetMusicClientCommands.feedback;
import static net.minecraft.commands.Commands.literal;
import static net.minecraft.commands.Commands.argument;

/** 播放延迟记录与视频性能测试。 */
final class PlaybackBenchClientCommands {
    private PlaybackBenchClientCommands() {}


    static LiteralArgumentBuilder<CommandSourceStack> tree() {
        LiteralArgumentBuilder<CommandSourceStack> bench = literal("bench")
                .then(literal("status").executes(PlaybackBenchClientCommands::showBenchStatus))
                .then(literal("reset").executes(PlaybackBenchClientCommands::resetBench))
                .then(literal("mark")
                        .then(argument("label", StringArgumentType.greedyString())
                                .executes(ctx -> markBench(ctx, StringArgumentType.getString(ctx, "label"))))
                        .executes(ctx -> markBench(ctx, "manual")))
                .then(literal("perceived")
                        .then(argument("delayMs", IntegerArgumentType.integer(-10_000, 10_000))
                                .then(argument("note", StringArgumentType.greedyString())
                                        .executes(ctx -> perceivedBench(ctx,
                                                IntegerArgumentType.getInteger(ctx, "delayMs"),
                                                StringArgumentType.getString(ctx, "note"))))
                                .executes(ctx -> perceivedBench(ctx,
                                        IntegerArgumentType.getInteger(ctx, "delayMs"), ""))));

        LiteralArgumentBuilder<CommandSourceStack> videoBench = literal("video")
                .then(literal("cpu-bars")
                        .executes(ctx -> startCpuBarsBench(ctx, false))
                        .then(literal("ignoreSlowFrames")
                                .executes(ctx -> startCpuBarsBench(ctx, true))))
                .then(literal("bili-real")
                        .executes(ctx -> startBiliRealBench(ctx, false))
                        .then(literal("ignoreSlowFrames")
                                .executes(ctx -> startBiliRealBench(ctx, true))));
        return bench.then(videoBench);
    }

    private static int showBenchStatus(CommandContext<CommandSourceStack> ctx) {
        PlaybackLatencyBench.logNow();
        feedback(Component.literal(PlaybackLatencyBench.enabled()
                ? "播放延迟Bench已开启，详细数据已输出到日志"
                : "播放延迟Bench未开启；runClient 加 -PncpbPlaybackLatencyBench=true"));
        return 1;
    }

    private static int resetBench(CommandContext<CommandSourceStack> ctx) {
        PlaybackLatencyBench.reset();
        feedback(Component.literal("播放延迟Bench已重置"));
        return 1;
    }

    private static int markBench(CommandContext<CommandSourceStack> ctx, String label) {
        PlaybackLatencyBench.markUser(label);
        feedback(Component.literal("播放延迟Bench标记: " + label));
        return 1;
    }

    private static int perceivedBench(CommandContext<CommandSourceStack> ctx, int delayMs, String note) {
        PlaybackLatencyBench.recordPerceivedDelay(delayMs, note);
        feedback(Component.literal("播放延迟Bench听感记录: " + delayMs + "ms"));
        return 1;
    }

    private static int startCpuBarsBench(CommandContext<CommandSourceStack> ctx, boolean ignoreSlowFrames) {
        boolean started = VideoRenderStressBench.startCommand(ignoreSlowFrames);
        feedback(Component.literal(started
                ? "CPU彩条视频Bench已启动；" + slowFramePolicy(ignoreSlowFrames)
                : "CPU彩条视频Bench已在运行"));
        return started ? 1 : 0;
    }

    private static int startBiliRealBench(CommandContext<CommandSourceStack> ctx, boolean ignoreSlowFrames) {
        boolean started = BiliRealVideoPlaybackBench.startCommand(ignoreSlowFrames);
        feedback(Component.literal(started
                ? "B站真实解析视频Bench已启动；" + slowFramePolicy(ignoreSlowFrames)
                : "B站真实解析视频Bench已在运行"));
        return started ? 1 : 0;
    }

    private static String slowFramePolicy(boolean ignoreSlowFrames) {
        return ignoreSlowFrames ? "将无视过慢帧继续跑完更高分辨率" : "遇到过慢帧会停止后续更高分辨率";
    }
}
