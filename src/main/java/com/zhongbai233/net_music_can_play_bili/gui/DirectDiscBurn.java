package com.zhongbai233.net_music_can_play_bili.gui;

import com.github.tartaricacid.netmusic.item.ItemMusicCD;
import com.github.tartaricacid.netmusic.network.NetworkHandler;
import com.github.tartaricacid.netmusic.network.message.SetMusicIDMessage;
import com.zhongbai233.net_music_can_play_bili.media.direct.DirectMediaProbe;
import com.zhongbai233.net_music_can_play_bili.util.concurrent.CancellableTaskFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.net.URI;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** NetMusic 电脑的第三方直链刻录流程。后台探测完成后只写入发起请求时的唱片。 */
public final class DirectDiscBurn {
    private long generation;
    private CancellableTaskFuture<DirectMediaProbe> probe;

    public void cancel() {
        generation++;
        if (probe != null) {
            probe.cancel(true);
            probe = null;
        }
    }

    public void start(URI location, String name, int seconds, boolean readOnly, Supplier<ItemStack> slot,
            BooleanSupplier current, Consumer<Component> tips) {
        cancel();
        long ticket = generation;
        ItemStack disc = slot.get().copy();
        var previous = ItemMusicCD.getSongInfo(disc);
        if (disc.isEmpty() || previous != null && previous.readOnly) {
            tips.accept(Component.translatable(
                    disc.isEmpty() ? "gui.netmusic.cd_burner.cd_is_empty" : "gui.netmusic.cd_burner.cd_read_only"));
            return;
        }
        tips.accept(Component.translatable("gui.net_music_can_play_bili.direct.probing"));
        Minecraft client = Minecraft.getInstance();
        probe = DirectMediaProbe.inspectAsync(location, seconds);
        probe.whenComplete((media, error) -> client.execute(() -> {
            if (ticket != generation)
                return;
            probe = null;
            if (!current.getAsBoolean() || !ItemStack.matches(disc, slot.get()))
                return;
            if (error != null) {
                Throwable cause = error.getCause() == null ? error : error.getCause();
                String reason = cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
                tips.accept(Component.translatable("gui.net_music_can_play_bili.direct.failed", reason));
                return;
            }
            int duration = media.seconds();
            if (duration <= 0) {
                tips.accept(Component.translatable("gui.net_music_can_play_bili.direct.unknown_duration"));
                return;
            }
            ItemMusicCD.SongInfo song = new ItemMusicCD.SongInfo(
                    media.kind().store(location), name.isBlank() ? media.title() : name, duration, readOnly);
            NetworkHandler.sendToServer(new SetMusicIDMessage(song));
            tips.accept(Component.empty());
        }));
    }
}
