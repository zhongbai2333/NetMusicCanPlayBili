package com.zhongbai233.net_music_can_play_bili.client;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.zhongbai233.net_music_can_play_bili.client.pad.PadMapClientCache;
import com.zhongbai233.net_music_can_play_bili.gui.HolographicScreenConfigTestScreen;
import net.minecraft.client.Minecraft;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

import static com.zhongbai233.net_music_can_play_bili.client.NetMusicClientCommands.feedback;
import static net.minecraft.commands.Commands.literal;

/** 客户端设备的界面与本地缓存命令。 */
final class DeviceClientCommands {
    private DeviceClientCommands() {}


    static LiteralArgumentBuilder<CommandSourceStack> hologlassCommands() {
        return literal("hologlass")
                .then(literal("config").executes(DeviceClientCommands::openHolographicGlassesConfig))
                .then(literal("test").executes(DeviceClientCommands::openHolographicScreenConfigTest));
    }

    static LiteralArgumentBuilder<CommandSourceStack> padCommands() {
        return literal("pad")
                .then(literal("cache")
                        .then(literal("status").executes(DeviceClientCommands::showPadMapCacheStatus))
                        .then(literal("save").executes(DeviceClientCommands::savePadMapCache))
                        .then(literal("refresh").executes(DeviceClientCommands::refreshPadMapCache)));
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
