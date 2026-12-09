package com.zhongbai233.net_music_can_play_bili.client;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.suggestion.Suggestion;
import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import net.minecraft.commands.CommandSourceStack;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** 对生产命令树进行无界面解析和补全，防止整理入口时遗漏兼容路径。 */
class ClientCommandRegistrationTest {
    @Test
    void rejectsRetiredRootNamesAndPaths() {
        var dispatcher = dispatcher();
        var source = mock(CommandSourceStack.class);
        assertNull(dispatcher.getRoot().getChild("netmusicbiliclient"));
        var root = dispatcher.getRoot().getChild("ncpbc");
        assertNull(root.getChild("acoustics"));
        assertNull(root.getChild("dolby"));
        for (String command : new String[]{"ncpbc acoustics reverb mlp on", "ncpbc dolby joc on",
                "ncpbc audio dolby source status", "ncpbc debug playback audio dump",
                "ncpbc debug playback video ui", "netmusicbiliclient status"}) {
            assertTrue(dispatcher.parse(command, source).getReader().canRead(), command);
        }
    }

    @Test
    void keepsTheCanonicalCommandsAndTypedArguments() {
        var dispatcher = dispatcher();
        var source = mock(CommandSourceStack.class);
        for (String path : new String[]{"", " help", " help audio", " status", " video status", " video placeholders",
                " video retry", " pad cache status", " pad cache save", " pad cache refresh", " hologlass config",
                " hologlass test", " debug playback", " debug playback dump", " debug audio off", " debug video both",
                " audio acoustics off", " audio reflections budget 24", " audio diffraction on", " audio crossover off",
                " audio monitor", " audio reverb on", " audio mlp", " audio mlp on", " audio hud neurons", " audio hud 3d",
                " audio hud output 40", " audio rays freeze", " audio dolby objects 64", " audio status",
                " bench status", " bench reset", " bench mark", " bench mark a label with spaces",
                " bench perceived -25 a short note", " bench video cpu-bars ignoreSlowFrames",
                " bench video bili-real ignoreSlowFrames"}) {
            assertNotNull(action(dispatcher, source, "ncpbc" + path));
        }
        var parsed = dispatcher.parse("ncpbc audio hud output 12", source);
        assertEquals(12, parsed.getContext().build(parsed.getReader().getString()).getArgument("index", Integer.class));
        for (String invalid : new String[]{"ncpbc audio hud output 41", "ncpbc audio hud output 0",
                "ncpbc audio dolby objects 65", "ncpbc audio reflections budget 7"})
            assertTrue(dispatcher.parse(invalid, source).getReader().canRead(), invalid);
    }

    @Test
    void canonicalShortcutsCompleteAndAppearInTheGroupGuide() {
        var dispatcher = dispatcher();
        var source = mock(CommandSourceStack.class);
        for (var prefix : Map.of("ncpbc audio ml", "mlp", "ncpbc audio hud 3", "3d", "ncpbc debug vi", "video").entrySet()) {
            var suggestions = dispatcher.getCompletionSuggestions(dispatcher.parse(prefix.getKey(), source)).join().getList();
            assertTrue(suggestions.stream().map(Suggestion::getText).anyMatch(prefix.getValue()::equals), prefix.getKey());
        }
        var audio = dispatcher.getRoot().getChild("ncpbc").getChild("audio");
        var usage = dispatcher.getSmartUsage(audio, source);
        assertTrue(usage.containsKey(audio.getChild("hud")));
        assertTrue(usage.containsKey(audio.getChild("mlp")));
        assertNotNull(action(dispatcher, source, "ncpbc help audio"));
    }

    private static CommandDispatcher<CommandSourceStack> dispatcher() {
        PlatformBootstrap.init();
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        NetMusicClientCommands.register(dispatcher);
        return dispatcher;
    }

    private static Command<CommandSourceStack> action(CommandDispatcher<CommandSourceStack> dispatcher,
            CommandSourceStack source, String command) {
        var result = dispatcher.parse(command, source);
        assertFalse(result.getReader().canRead(), command);
        var action = result.getContext().getCommand();
        assertNotNull(action, command);
        return action;
    }
}
