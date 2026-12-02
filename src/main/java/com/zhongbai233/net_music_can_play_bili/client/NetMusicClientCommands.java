package com.zhongbai233.net_music_can_play_bili.client;

import com.zhongbai233.net_music_can_play_bili.media.audio.ReflectionPerformanceMonitor;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.zhongbai233.net_music_can_play_bili.bili.BiliConfig;
import com.zhongbai233.net_music_can_play_bili.bili.BiliPlaybackDiagnostics;
import com.zhongbai233.net_music_can_play_bili.client.audio.ClientAudioOutputRegistry;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerRayDebug;
import com.zhongbai233.net_music_can_play_bili.media.audio.OpenALSpatialAudio;
import com.zhongbai233.net_music_can_play_bili.client.pad.PadMapClientCache;
import com.zhongbai233.net_music_can_play_bili.gui.HolographicScreenConfigTestScreen;
import com.zhongbai233.net_music_can_play_bili.gui.VideoPlaceholderDebugScreen;
import com.zhongbai233.net_music_can_play_bili.client.renderer.video.VideoBillboardPreview;
import com.zhongbai233.net_music_can_play_bili.client.debug.PlaybackDebugMode;
import com.zhongbai233.net_music_can_play_bili.client.debug.PlaybackRangeDebugRenderer;
import com.zhongbai233.net_music_can_play_bili.client.debug.VideoPlaybackDebugRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/** 客户端命令：/netmusicbiliclient status、/ncpbc dolby ... */
@EventBusSubscriber(value = Dist.CLIENT)
public final class NetMusicClientCommands {
    public static final String ROOT_COMMAND = "netmusicbiliclient";
    public static final String SHORT_ROOT_COMMAND = "ncpbc";

    private NetMusicClientCommands() {
    }

    @SubscribeEvent
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(clientRoot(ROOT_COMMAND));
        dispatcher.register(clientRoot(SHORT_ROOT_COMMAND));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> clientRoot(String name) {
        return literal(name)
                .then(literal("status").executes(NetMusicClientCommands::showPlaybackStatus))
                .then(literal("acoustics")
                        .executes(ctx -> showSpeakerAcoustics())
                        .then(literal("on").executes(ctx -> setSpeakerAcoustics(true)))
                        .then(literal("off").executes(ctx -> setSpeakerAcoustics(false)))
                        .then(literal("monitor").executes(ctx -> showReflectionMonitor()))
                        .then(literal("reflections")
                                .executes(ctx -> showSpeakerAcoustics())
                                .then(literal("on").executes(ctx -> setSpeakerReflections(true)))
                                .then(literal("off").executes(ctx -> setSpeakerReflections(false)))
                                .then(literal("budget").executes(ctx -> showSpeakerAcoustics())
                                        .then(literal("auto").executes(ctx -> setReflectionBudget(0)))
                                        .then(argument("paths", IntegerArgumentType.integer(8, BiliConfig.MAX_ACOUSTIC_PATHS))
                                                .executes(ctx -> setReflectionBudget(IntegerArgumentType.getInteger(ctx, "paths"))))))
                        .then(literal("diffraction")
                                .executes(ctx -> showSpeakerAcoustics())
                                .then(literal("on").executes(ctx -> setSpeakerDiffraction(true)))
                                .then(literal("off").executes(ctx -> setSpeakerDiffraction(false))))
                        .then(literal("crossover")
                                .executes(ctx -> showCrossover())
                                .then(literal("on").executes(ctx -> setCrossover(true)))
                                .then(literal("off").executes(ctx -> setCrossover(false))))
                        .then(literal("reverb")
                                .executes(ctx -> showSpeakerAcoustics())
                                .then(literal("on").executes(ctx -> setSpeakerReverb(true)))
                                .then(literal("off").executes(ctx -> setSpeakerReverb(false))))
                        .then(literal("debug")
                                .executes(ctx -> setSpeakerRayDebug(!SpeakerRayDebug.isEnabled()))
                                .then(literal("on").executes(ctx -> setSpeakerRayDebug(true)))
                                .then(literal("off").executes(ctx -> setSpeakerRayDebug(false)))
                                .then(literal("freeze").executes(ctx -> freezeSpeakerRays()))))
                .then(hologlassCommands())
                .then(padCommands())
                .then(videoCommands())
                .then(debugCommands())
                .then(benchCommands())
                .then(dolbyCommands());
    }

    /** 即时切换本地实体音箱效果，保留当前播放时间线。 */
    private static int setSpeakerAcoustics(boolean enabled) {
        ReflectionPerformanceMonitor.CLIENT.interrupt();
        BiliConfig.speakerOcclusionEnabled = enabled;
        if (!enabled) SpeakerRayDebug.clearSamples();
        BiliConfig.save();
        return showSpeakerAcoustics();
    }

    private static int setSpeakerReflections(boolean enabled) {
        ReflectionPerformanceMonitor.CLIENT.interrupt();
        BiliConfig.speakerReflectionsEnabled = enabled;
        if (!enabled) SpeakerRayDebug.clearReflections();
        BiliConfig.save();
        return showSpeakerAcoustics();
    }

    private static int setReflectionBudget(int paths) {
        ReflectionPerformanceMonitor.CLIENT.reset();
        BiliConfig.speakerReflectionBudget = paths;
        OpenALSpatialAudio.applyReflectionBudget();
        BiliConfig.save();
        return showSpeakerAcoustics();
    }

    private static int setSpeakerDiffraction(boolean enabled) {
        BiliConfig.speakerDiffractionEnabled = enabled;
        if (!enabled) SpeakerRayDebug.clearDiffraction();
        BiliConfig.save();
        return showSpeakerAcoustics();
    }

    private static int setSpeakerReverb(boolean enabled) {
        BiliConfig.speakerReverbEnabled = enabled;
        BiliConfig.save();
        return showSpeakerAcoustics();
    }

    private static int setCrossover(boolean enabled) {
        BiliConfig.speakerBassManagementEnabled = enabled;
        BiliConfig.save();
        return showCrossover();
    }

    private static int showCrossover() {
        feedback(Component.translatable("message.net_music_can_play_bili.speaker_crossover",
                Component.translatable(BiliConfig.speakerBassManagementEnabled ? "options.on" : "options.off")));
        return 1;
    }

    private static int showSpeakerAcoustics() {
        showCrossover();
        feedback(Component.translatable("message.net_music_can_play_bili.speaker_acoustics",
                Component.translatable(BiliConfig.speakerOcclusionEnabled ? "options.on" : "options.off")));
        feedback(Component.translatable("message.net_music_can_play_bili.speaker_reflections",
                Component.translatable(BiliConfig.speakerReflectionsEnabled ? "options.on" : "options.off")));
        showReflectionMonitor();
        feedback(Component.translatable("message.net_music_can_play_bili.speaker_diffraction",
                Component.translatable(BiliConfig.speakerDiffractionEnabled ? "options.on" : "options.off")));
        feedback(Component.translatable("message.net_music_can_play_bili.speaker_reverb",
                Component.translatable(BiliConfig.speakerReverbEnabled ? "options.on" : "options.off")));
        return 1;
    }

    /** 查看本机此刻的预算和最近一次实际播放窗口的测量结果。 */
    private static int showReflectionMonitor() {
        feedback(Component.translatable("message.net_music_can_play_bili.speaker_reflection_budget",
                BiliConfig.speakerReflectionBudget == 0 ? Component.translatable("message.net_music_can_play_bili.budget_auto", BiliConfig.acousticPathLimit())
                        : Component.literal(Integer.toString(BiliConfig.speakerReflectionBudget))));
        var metrics = ReflectionPerformanceMonitor.CLIENT.snapshot();
        String prefix = "message.net_music_can_play_bili.monitor.";
        feedback(Component.translatable(prefix + "report", Component.translatable(prefix + (BiliConfig.speakerReflectionBudget == 0 ? metrics.state() : "manual")),
                metrics.playing(), metrics.demand(), Math.round(metrics.worldMillis() * 10) / 10.0,
                Math.round(metrics.audioMillis() * 10) / 10.0, Math.round(metrics.frameMillis() * 10) / 10.0,
                Component.translatable(prefix + metrics.cause())));
        return 1;
    }

    /** 切换本机射线显示，仅在有实际声学采样时产生线段。 */
    private static int setSpeakerRayDebug(boolean enabled) {
        SpeakerRayDebug.setEnabled(enabled);
        feedback(Component.translatable(enabled ? "message.net_music_can_play_bili.rays.on"
                : "message.net_music_can_play_bili.rays.off"));
        if (enabled && !BiliConfig.speakerOcclusionEnabled) {
            feedback(Component.translatable("message.net_music_can_play_bili.rays.need_acoustics"));
        }
        return 1;
    }

    /** 固定世界坐标，让玩家可以走开观察同一组射线。 */
    private static int freezeSpeakerRays() {
        boolean frozen = SpeakerRayDebug.freeze();
        feedback(frozen ? SpeakerRayDebug.frozenSummary() : Component.translatable("message.net_music_can_play_bili.rays.empty"));
        return frozen ? 1 : 0;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> debugCommands() {
        return literal("debug")
                .then(literal("playback")
                        .executes(ctx -> togglePlaybackDebug())
                        .then(literal("on").executes(ctx -> setPlaybackDebug(true)))
                        .then(literal("off").executes(ctx -> setPlaybackDebug(false)))
                        .then(literal("ui").executes(ctx -> setPlaybackDebugMode(PlaybackDebugMode.UI)))
                        .then(literal("range").executes(ctx -> setPlaybackDebugMode(PlaybackDebugMode.RANGE)))
                        .then(literal("both").executes(ctx -> setPlaybackDebugMode(PlaybackDebugMode.BOTH)))
                        .then(literal("toggle").executes(ctx -> togglePlaybackDebug()))
                        .then(literal("status").executes(ctx -> showPlaybackDebugStatus()))
                        .then(literal("dump").executes(ctx -> dumpPlaybackDebugStatus()))
                        .then(audioDebugCommands())
                        .then(videoDebugCommands()));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> audioDebugCommands() {
        return literal("audio")
                .executes(ctx -> toggleAudioDebug())
                .then(literal("on").executes(ctx -> setAudioDebug(true)))
                .then(literal("off").executes(ctx -> setAudioDebug(false)))
                .then(literal("ui").executes(ctx -> setAudioDebugMode(PlaybackDebugMode.UI)))
                .then(literal("range").executes(ctx -> setAudioDebugMode(PlaybackDebugMode.RANGE)))
                .then(literal("both").executes(ctx -> setAudioDebugMode(PlaybackDebugMode.BOTH)))
                .then(literal("toggle").executes(ctx -> toggleAudioDebug()))
                .then(literal("status").executes(ctx -> showAudioDebugStatus()))
                .then(literal("dump").executes(ctx -> dumpAudioDebugStatus()));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> videoDebugCommands() {
        return literal("video")
                .executes(ctx -> toggleVideoDebug())
                .then(literal("on").executes(ctx -> setVideoDebug(true)))
                .then(literal("off").executes(ctx -> setVideoDebug(false)))
                .then(literal("ui").executes(ctx -> setVideoDebugMode(PlaybackDebugMode.UI)))
                .then(literal("range").executes(ctx -> setVideoDebugMode(PlaybackDebugMode.RANGE)))
                .then(literal("both").executes(ctx -> setVideoDebugMode(PlaybackDebugMode.BOTH)))
                .then(literal("toggle").executes(ctx -> toggleVideoDebug()))
                .then(literal("status").executes(ctx -> showVideoDebugStatus()))
                .then(literal("dump").executes(ctx -> dumpVideoDebugStatus()));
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

    private static LiteralArgumentBuilder<CommandSourceStack> hologlassCommands() {
        return literal("hologlass")
                .then(literal("config").executes(NetMusicClientCommands::openHolographicGlassesConfig))
                .then(literal("test").executes(NetMusicClientCommands::openHolographicScreenConfigTest));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> padCommands() {
        return literal("pad")
                .then(literal("cache")
                        .then(literal("status").executes(NetMusicClientCommands::showPadMapCacheStatus))
                        .then(literal("save").executes(NetMusicClientCommands::savePadMapCache))
                        .then(literal("refresh").executes(NetMusicClientCommands::refreshPadMapCache)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> videoCommands() {
        return literal("video")
                .then(literal("status").executes(NetMusicClientCommands::showVideoLifecycleStatus))
                .then(literal("placeholders").executes(NetMusicClientCommands::openVideoPlaceholderDebug))
                .then(literal("retry").executes(NetMusicClientCommands::retryFailedVideos));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> benchCommands() {
        LiteralArgumentBuilder<CommandSourceStack> bench = literal("bench")
                .then(literal("status").executes(NetMusicClientCommands::showBenchStatus))
                .then(literal("reset").executes(NetMusicClientCommands::resetBench))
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

    private static LiteralArgumentBuilder<CommandSourceStack> dolbyCommands() {
        return literal("dolby")
                .then(literal("joc")
                        .then(literal("on").executes(ctx -> setJoc(ctx, true)))
                        .then(literal("off").executes(ctx -> setJoc(ctx, false)))
                        .then(literal("toggle").executes(ctx -> setJoc(ctx, !BiliConfig.dolbyJocEnabled)))
                        .then(literal("status").executes(NetMusicClientCommands::showJocStatus)))
                .then(literal("objects")
                        .then(literal("status").executes(NetMusicClientCommands::showObjectLimit))
                        .then(argument("count", IntegerArgumentType.integer(0, 64))
                                .executes(ctx -> setObjectLimit(ctx,
                                        IntegerArgumentType.getInteger(ctx, "count")))))
                .then(literal("source")
                        .then(literal("status").executes(NetMusicClientCommands::showSourceStatus)));
    }

    private static int openHolographicGlassesConfig(CommandContext<CommandSourceStack> ctx) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> minecraft.setScreen(new HolographicScreenConfigTestScreen(true)));
        feedback(Component.literal("已打开全息眼镜配置界面"));
        return 1;
    }

    private static int openHolographicScreenConfigTest(CommandContext<CommandSourceStack> ctx) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> minecraft.setScreen(new HolographicScreenConfigTestScreen()));
        feedback(Component.literal("已打开全息屏幕配置测试界面"));
        return 1;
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
        feedback(Component.literal(com.zhongbai233.net_music_can_play_bili.client.sync
                .ClientAiSubtitleRegistry.describe()));
        return 1;
    }

    private static void feedback(Component msg) {
        var player = Minecraft.getInstance().player;
        if (player != null) {
            player.sendSystemMessage(msg);
        }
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

    private static int showSourceStatus(CommandContext<CommandSourceStack> ctx) {
        for (String line : ClientAudioOutputRegistry.describeActiveSources()) {
            feedback(Component.literal(line));
        }
        return 1;
    }

    private static int showPlaybackStatus(CommandContext<CommandSourceStack> ctx) {
        for (String line : BiliPlaybackDiagnostics.describeCurrentPlayback()) {
            feedback(Component.literal(line));
        }
        return 1;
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

    private static int showPadMapCacheStatus(CommandContext<CommandSourceStack> ctx) {
        feedback(Component.literal("Pad地图缓存: " + PadMapClientCache.describeStatus()));
        return 1;
    }

    private static int savePadMapCache(CommandContext<CommandSourceStack> ctx) {
        PadMapClientCache.flushDiskCache();
        feedback(Component.literal("Pad地图缓存已尝试落盘: " + PadMapClientCache.diskCachePath()));
        return 1;
    }

    private static int refreshPadMapCache(CommandContext<CommandSourceStack> ctx) {
        int cleared = PadMapClientCache.clearAllCaches(true);
        feedback(Component.literal("Pad地图缓存已刷新: clearedMemoryCells=" + cleared));
        return 1;
    }

}
