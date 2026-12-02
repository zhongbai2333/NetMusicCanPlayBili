# Device artwork by 很可能是会说话的狗

The 12 Blockbench projects in this directory are the sources for the six blocks and six handheld or wearable items in the game. Each project contains its editable textures.

The game uses the first turntable design. Its cabinet, lid and tonearm come from the artist. The rotating disc comes from the installed NetMusic mod. Both source projects omit the upstream reference disc and its texture pixels. The second design is preserved in the alternatives folder. [Alternate turntable](alternates/现代唱片机2.bbmodel) · [NetMusic artwork license](https://github.com/TartaricAcid/NetMusic/blob/1.20/LICENSE-ASSETS)

| Source file | In-game device |
| --- | --- |
| 现代唱片机.bbmodel | Modern Turntable |
| 直播机.bbmodel | Live Streamer |
| 中控台.bbmodel | Control Console |
| 投影仪.bbmodel | Video Projector |
| 歌词投影仪.bbmodel | Lyric Projector |
| 音响.bbmodel | Speaker |
| MP3.bbmodel | MP4 |
| Pad.bbmodel | Pad |
| 举报器.bbmodel | Media Management Tool |
| 全息眼镜.bbmodel | Holographic Glasses |
| 猫耳耳机.bbmodel | Cat Ear Headphones |
| 隐形耳机.bbmodel | Invisible Headphones |

Both projectors include named active and idle textures. In the game, the base stays fixed, the fork turns horizontally, and the lens tilts toward the center of the projection. Each project embeds the original animated texture on a thin surface in front of the lens. Play the texture animation in Blockbench to see the video viewfinder breathe every two seconds or the lyric bars scroll and pause over a three-second loop. The exporter writes the same frame order and timing to the game.

The speaker project has three nested groups. Select 水平转架 to turn the fork around its local Y axis, or 俯仰箱体 to tilt the cabinet around its local X axis. The game uses these same pivots for floor, wall and ceiling mounts. The cabinet retains the artist’s original UV layout. [Original speaker artwork](alternates/音响原稿.bbmodel)

The exporter also derives the turntable poses, the speaker indicator and the console’s upper and lower sections. The Media Management Tool has a shallower screen surround, and the Holographic Glasses have one copy of each lens.

To update the game assets after editing a project, run `python3 tools/export_device_art.py` from the repository root with Pillow installed. The exporter preserves the existing in-game display transforms. The mod JAR includes the 12 editable sources in `META-INF/artwork/source/`. [Exporter](../../tools/export_device_art.py)

The contributed models and textures, including their game adaptations, are licensed under the GNU Library General Public License, version 2 only (`LGPL-2.0-only`). The original project’s MIT notice also applies to any pre-existing material retained in the models. [Artwork license](LICENSE) · [Original project notice](../../LICENSE)
