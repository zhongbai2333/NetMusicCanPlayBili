package com.zhongbai233.net_music_can_play_bili.client;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

import java.util.List;

import static net.minecraft.commands.Commands.literal;

/** 注册客户端命令入口、功能分组与可点击的帮助。 */
@EventBusSubscriber(Dist.CLIENT)
public final class NetMusicClientCommands {
    public static final String ROOT_COMMAND = "ncpbc";
    private static final List<String> HELP_GROUPS = List.of("audio", "video", "pad", "hologlass", "debug", "bench");

    private NetMusicClientCommands() {}

    @SubscribeEvent
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        register(event.getDispatcher());
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var help = literal("help").executes(ctx -> showHelp());
        for (var group : HELP_GROUPS) {
            help.then(literal(group).executes(ctx -> showGroup(dispatcher, ctx.getSource(), group)));
        }

        var sources = literal("status").executes(PlaybackClientCommands::showSourceStatus).build();
        var dolby = PlaybackClientCommands.dolbyCommands().build();
        var root = literal(ROOT_COMMAND).executes(ctx -> showHelp())
                .then(help)
                .then(literal("status").executes(PlaybackClientCommands::showPlaybackStatus))
                .then(PlaybackClientCommands.videoCommands())
                .then(DeviceClientCommands.padCommands())
                .then(DeviceClientCommands.hologlassCommands())
                .then(PlaybackDebugClientCommands.tree())
                .then(PlaybackBenchClientCommands.tree());
        SpeakerAcousticsClientCommands.addTo(root, dolby, sources);
        dispatcher.register(root);
    }

    private static int showHelp() {
        String prefix = "/" + ROOT_COMMAND;
        feedback(suggest(prefix + " status", prefix + " status"));
        var groups = Component.empty();
        for (var group : HELP_GROUPS) {
            if (!groups.getSiblings().isEmpty()) groups.append(Component.literal("  ·  "));
            String command = prefix + " help " + group;
            groups.append(suggest(group, command));
        }
        feedback(groups);
        return 1;
    }

    private static int showGroup(CommandDispatcher<CommandSourceStack> dispatcher, CommandSourceStack source, String group) {
        var node = dispatcher.findNode(List.of(ROOT_COMMAND, group));
        String prefix = "/" + ROOT_COMMAND + " " + group;
        feedback(suggest(prefix, prefix));
        dispatcher.getSmartUsage(node, source).forEach((child, usage) ->
                feedback(suggest("  " + usage, prefix + " " + child.getName() + " ")));
        return 1;
    }

    private static Component suggest(String text, String command) {
        return Component.literal(text).withStyle(style -> style.withColor(ChatFormatting.AQUA)
                .withClickEvent(new ClickEvent.SuggestCommand(command)));
    }

    static void feedback(Component message) {
        var player = Minecraft.getInstance().player;
        if (player != null) player.sendSystemMessage(message);
    }
}
