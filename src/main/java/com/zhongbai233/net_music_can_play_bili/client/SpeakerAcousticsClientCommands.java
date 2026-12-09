package com.zhongbai233.net_music_can_play_bili.client;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.zhongbai233.net_music_can_play_bili.bili.BiliConfig;
import com.zhongbai233.net_music_can_play_bili.client.audio.ClientAudioOutputRegistry;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerRayDebug;
import com.zhongbai233.net_music_can_play_bili.client.debug.LearnedRoomHudRenderer;
import com.zhongbai233.net_music_can_play_bili.media.audio.OpenALSpatialAudio;
import com.zhongbai233.net_music_can_play_bili.media.audio.ReflectionPerformanceMonitor;

import java.util.function.Function;
import java.util.function.IntSupplier;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

import static com.zhongbai233.net_music_can_play_bili.client.NetMusicClientCommands.feedback;
import static net.minecraft.commands.Commands.literal;
import static net.minecraft.commands.Commands.argument;

/** 实体音箱效果与可视化命令。 */
final class SpeakerAcousticsClientCommands {
    private SpeakerAcousticsClientCommands() {}

    static void addTo(LiteralArgumentBuilder<CommandSourceStack> root, LiteralCommandNode<CommandSourceStack> dolby,
            LiteralCommandNode<CommandSourceStack> sources) {
        var acoustics = setting("acoustics", SpeakerAcousticsClientCommands::showSpeakerAcoustics,
                SpeakerAcousticsClientCommands::setSpeakerAcoustics).build();
        var monitor = literal("monitor").executes(ctx -> showReflectionMonitor()).build();
        var reflection = setting("reflections", SpeakerAcousticsClientCommands::showSpeakerAcoustics,
                SpeakerAcousticsClientCommands::setSpeakerReflections)
                .then(literal("budget").executes(ctx -> showSpeakerAcoustics())
                        .then(literal("auto").executes(ctx -> setReflectionBudget(0)))
                        .then(argument("paths", IntegerArgumentType.integer(8, BiliConfig.MAX_ACOUSTIC_PATHS))
                                .executes(ctx -> setReflectionBudget(IntegerArgumentType.getInteger(ctx, "paths")))))
                .build();
        var diffraction = setting("diffraction", SpeakerAcousticsClientCommands::showSpeakerAcoustics,
                SpeakerAcousticsClientCommands::setSpeakerDiffraction).build();
        var crossover = setting("crossover", SpeakerAcousticsClientCommands::showCrossover,
                SpeakerAcousticsClientCommands::setCrossover).build();
        var reverb = setting("reverb", SpeakerAcousticsClientCommands::showSpeakerAcoustics,
                SpeakerAcousticsClientCommands::setSpeakerReverb).build();
        var mlp = setting("mlp", SpeakerAcousticsClientCommands::showLearnedReverb,
                SpeakerAcousticsClientCommands::setLearnedReverb)
                .then(literal("status").executes(ctx -> showLearnedReverb())).build();
        var hud = hud().build();
        var rays = setting("rays", () -> setSpeakerRayDebug(!SpeakerRayDebug.isEnabled()),
                SpeakerAcousticsClientCommands::setSpeakerRayDebug)
                .then(literal("freeze").executes(ctx -> freezeSpeakerRays())).build();

        root.then(literal("audio").executes(sources.getCommand())
                .then(sources)
                .then(acoustics).then(reflection).then(diffraction).then(reverb).then(crossover)
                .then(mlp).then(hud).then(rays).then(monitor).then(dolby));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> hud() {
        return setting("hud", () -> setLearnedHud(!ClientAudioOutputRegistry.learnedRoomHudEnabled()),
                SpeakerAcousticsClientCommands::setLearnedHud)
                .then(literal("status").executes(ctx -> showLearnedHud()))
                .then(literal("neurons").executes(ctx -> showLearnedNeurons(-1)))
                .then(literal("3d").executes(ctx -> showLearnedNetwork()))
                .then(literal("output").then(argument("index", IntegerArgumentType.integer(1, 40))
                        .executes(ctx -> showLearnedNeurons(IntegerArgumentType.getInteger(ctx, "index") - 1))));
    }

    /** 注册开关及其默认操作，射线与 HUD 的默认操作仍为切换。 */
    private static LiteralArgumentBuilder<CommandSourceStack> setting(String name, IntSupplier action,
            Function<Boolean, Integer> change) {
        return literal(name).executes(ctx -> action.getAsInt())
                .then(literal("on").executes(ctx -> change.apply(true)))
                .then(literal("off").executes(ctx -> change.apply(false)));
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

    private static int setLearnedReverb(boolean enabled) {
        BiliConfig.speakerLearnedReverbEnabled = enabled;
        BiliConfig.save();
        return showLearnedReverb();
    }

    private static int showLearnedReverb() {
        feedback(Component.literal("MLP ").append(Component.translatable(
                BiliConfig.speakerLearnedReverbEnabled ? "options.on" : "options.off")));
        if (BiliConfig.speakerLearnedReverbEnabled) {
            feedback(Component.literal("MLP convolution " + ClientAudioOutputRegistry.learnedRoomSpeakers()
                    + " → " + ClientAudioOutputRegistry.learnedRoomGroups()));
        }
        return 1;
    }

    private static int setLearnedHud(boolean enabled) {
        if (enabled) LearnedRoomHudRenderer.acoustics();
        else ClientAudioOutputRegistry.setLearnedRoomHudEnabled(false);
        return showLearnedHud();
    }

    private static int showLearnedNeurons(int output) {
        LearnedRoomHudRenderer.neurons(output);
        return showLearnedHud();
    }

    private static int showLearnedNetwork() {
        LearnedRoomHudRenderer.network();
        return showLearnedHud();
    }

    private static int showLearnedHud() {
        feedback(Component.literal("MLP HUD ").append(Component.translatable(
                ClientAudioOutputRegistry.learnedRoomHudEnabled() ? "options.on" : "options.off")));
        return 1;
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
}
