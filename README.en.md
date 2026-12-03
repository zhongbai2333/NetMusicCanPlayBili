# NetMusicCanPlayBili

[简体中文](README.md) · English

Burn a Bilibili video, an audio file, or an MP4 video from a direct link onto a NetMusic CD and play it in Minecraft. Place a projector where you want the picture, put a speaker on either side of the room, and drop the disc onto the turntable. This NeoForge add-on also plays Bilibili live streams and lets map makers tie music to places in the world.

![A brass turntable, live receiver and mixing console in a screening room, with an acacia-lined river playing on the screen](docs/images/screening-room.webp)

## Set up a screening room

1. Place a CD in the NetMusic CD Burner and enter a Bilibili URL, BV ID, or av ID. Choose the part for a multi-part video. If it requires a login, scan the QR code on a NetMusic Computer. To record a third-party audio file or MP4, paste its direct HTTP(S) link into the computer. CDN links without filename extensions also work.
2. Right-click a Modern Turntable with the recorded Music CD to start playback. Sneak and right-click to pause, seek, or change the repeat setting. Hoppers can change discs, redstone can control playback, and a comparator can read playback progress.
3. Hold a Video Projector and right-click the turntable to link it. Mark two opposite screen corners, then right-click the mounting spot to install the projector. Sneak-use places it immediately. You can reframe the screen later in its settings. Link a Lyric Projector or a Speaker the same way. Right-click a placed speaker to choose left, right or a full mono mix. Select **Test position** to hear the direction, or **Advanced · 7.1.4** to assign surround and height channels. From your seat, sneak-use a speaker with both hands empty to aim its grille at you. High frequencies sound clearest in front.
4. For live video, enter a Bilibili room ID in a Live Streamer and start playback. Link a video projector and speakers to the streamer. For a custom layout, link a Control Console to the turntable or streamer and use its editor to position screens, captions, and sound sources.

Open **Speaker setup** on a turntable or live streamer to build a stereo room, a park PA, or a cinema. All three cinema presets (2.1, 7.1.4 and a 24-speaker auditorium) start with the screen. Place the projector and speakers where they fit. The guide links the devices to the source and assigns the speaker channels. Choose **Keep guide** for reminders about missing equipment, or **End guide** to stop reminders and keep listening. In a 7.1.4 room or a 24-speaker auditorium, use **Seat calibration** to audition each channel, adjust speaker levels and aim, and optionally align arrival times at your seat. If the room has a subwoofer, use `/ncpbc acoustics crossover on` to enable the 80 Hz crossover on your client.

![The screen from the side aisle of a 24-speaker auditorium, with wall-mounted and overhead speakers aimed at the seats](docs/images/cinema-auditorium.webp)

## Take the music with you

| Item | What you can do |
| --- | --- |
| MP4 | Carry up to 18 CDs. In your inventory, pick up a disc and click the MP4 to load it. Hold the player and right-click to choose a track, read subtitles, or watch in landscape. |
| Pad | Drag tracks onto a map and choose where each one plays. Keep the editable original and give other players a locked copy for a sound walk or an adventure map. |
| Media Management Tool | Link the turntable, MP4, or Pad to Invisible Headphones or Cat Ear Headphones for private listening. Link Holographic Glasses to see video in your own field of view. The frames are hidden when worn. |

All six blocks and six handheld or wearable items can be crafted at a crafting table. Brass-colored casings use vanilla copper ingots, while the small fittings on headphones and glasses use copper nuggets. Server operators can manage an allowlist and review reported sources. [Recipe reference (Chinese)](docs/play-guide.md#合成速查) · [Player guide (Chinese)](docs/play-guide.md) · [Server commands (Chinese)](docs/play-guide.md#服务器管理员附录)

## Installation

- Use **Minecraft Java Edition 26.1.2**, **Java 25**, and **NeoForge**. The project is built and tested against NeoForge 26.1.2.76.
- Put this add-on and **NetMusic 1.5.1 or later for the same Minecraft version** in the `mods` folder. On a multiplayer server, install matching copies on the server and on every client. [Download the add-on](https://github.com/zhongbai2333/NetMusicCanPlayBili/releases) · [Download NetMusic](https://modrinth.com/mod/net-music)
- Optionally install Curios to keep your helmet while wearing headphones or glasses in a head accessory slot. Servers using AreaControl can isolate public audio at region boundaries. [Curios](https://modrinth.com/mod/curios) · [AreaControl](https://github.com/teaconmc/AreaControl)

The JAR includes native decoders for x86_64 and ARM64 on Windows, macOS, and Linux. H.264 supports software decoding. AV1 requires a compatible GPU and driver. On Linux, the bundle also needs `libva.so.2`, `libva-drm.so.2`, `libdrm.so.2`, and glibc 2.35 or newer on both architectures. Bilibili login credentials are encrypted locally in the game directory. [Media support and Linux requirements (Chinese)](docs/release-native-capabilities.md) · [Privacy and configuration (Chinese)](docs/play-guide.md#配置与隐私)

## Development and license

With JDK 25, run `./gradlew build platformTest` from the repository root. On Windows, use `gradlew.bat build platformTest`. The mod JAR is written to `build/libs/`. [Development guide (Chinese)](docs/development.md) · [Report an issue](https://github.com/zhongbai2333/NetMusicCanPlayBili/issues)

Thanks to **很可能是会说话的狗** for refining the models and textures for all six blocks and six handheld or wearable items. The device artwork and its in-game adaptations are licensed under LGPL-2.0-only. NetMusic supplies the disc shown on the turntable during playback. [Blockbench art sources](design/artist-models) · [Artwork license](design/artist-models/LICENSE)

The mod source code is licensed under MIT. Bundled FFmpeg libraries and the ZXing QR encoder retain their own licenses. [MIT license](LICENSE) · [Third-party notices](src/main/resources/META-INF/THIRD-PARTY-NOTICES.md)
