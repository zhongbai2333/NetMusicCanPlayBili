package com.zhongbai233.net_music_can_play_bili.mixin;

import com.github.tartaricacid.netmusic.inventory.CDBurnerMenu;
import com.github.tartaricacid.netmusic.item.ItemMusicCD;
import com.zhongbai233.net_music_can_play_bili.media.direct.DirectMediaLink;
import java.util.regex.Pattern;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = CDBurnerMenu.class, remap = false)
public abstract class CDBurnerMenuMixin {
    // NetMusic writes this same canonical song URL for both song and radio IDs.
    @Unique
    private static final Pattern NCPB_NETEASE_TRACK = Pattern.compile(
            "https://music\\.163\\.com/song/media/outer/url\\?id=[0-9]+\\.mp3");

    @Inject(method = "setSongInfo", at = @At("HEAD"), cancellable = true)
    private void net_music_can_play_bili$checkBurnerSource(ItemMusicCD.SongInfo song, CallbackInfo ci) {
        String url = song == null ? null : song.songUrl;
        if (DirectMediaLink.recordingCandidate(url) != null && !NCPB_NETEASE_TRACK.matcher(url).matches()) {
            ci.cancel();
        }
    }
}
