# Embedded FFmpeg native libraries

> **Hardware-only AV1 bundle:** all six platform directories come from `media-min-v52` as one indivisible bundle.
> AV1 requires the platform hardware backend; an unavailable or failed AV1 backend falls back to H.264 hardware
> or software decoding. No AV1 software decoder and no HEVC decoder are bundled.

- Release: `media-min-v52`
- Repository: <https://github.com/zhongbai2333/FFmpeg>
- Release URL: <https://github.com/zhongbai2333/FFmpeg/releases/tag/media-min-v52>
- Source commit: `ceb7c16cd18b3d74b8329bde3351aea2f475be77`
- Upstream base: `71c745d4a118b31ed2fc1546805b30c273ca7081`
- FFmpeg runtime version (linux-arm64): `git-2026-12-10-ceb7c16`
- FFmpeg runtime version (linux-x86_64): `git-2026-12-10-ceb7c16`
- FFmpeg runtime version (macos-arm64): `git-2026-12-10-ceb7c16`
- FFmpeg runtime version (macos-x86_64): `git-2026-12-10-ceb7c16`
- FFmpeg runtime version (windows-arm64): `9.1.git`
- FFmpeg runtime version (windows-x86_64): `9.1.git`

| Platform | Asset | SHA-256 |
| --- | --- | --- |
| Linux ARM64 | `ffmpeg-media-linux-arm64.tar.gz` | `e48d8aea0f81f38d58aff0c25932eecfae09fb4f4818441f8909316e4da0d2e1` |
| Linux x86_64 | `ffmpeg-media-linux-x86_64.tar.gz` | `5c6270485c5654ad95c698a10e453fc0c0b2027814a87ff88a4f7401a858aa54` |
| macOS ARM64 | `ffmpeg-media-macos-arm64.tar.gz` | `d3b0fd9fd9d5e4b04b4ece44e387883b4c0d94dd51e8dcfda8a14f76dd32d2f8` |
| macOS x86_64 | `ffmpeg-media-macos-x86_64.tar.gz` | `e86f97e1bc991d9b58eb6576cead355610be748a700c166cc28cf1264c0d79bd` |
| Windows ARM64 | `ffmpeg-media-windows-arm64.tar.gz` | `42a865bafa2adfae4018fee51a67139ac3002368f43e41eb8063e06c2f7b03c6` |
| Windows x86_64 | `ffmpeg-media-windows-x86_64.tar.gz` | `9d91a11c4d0d4ff980061c6708109ce411a774366fcf51fa75d00375bd2d86ff` |

`native/SHA256SUMS` is the authoritative exact extracted-file manifest. Every platform contains the unmodified
`FFmpeg-LGPL-2.1.txt`. The release also carries the FFmpeg corresponding-source archive,
`changes.diff`, `BUILD-PROVENANCE.txt`, and its release-level `SHA256SUMS.txt`.

The libraries are architecture-specific and must not be mixed between releases. Linux dynamically requires the
host libva/libva-drm/libdrm dependency closure recorded by the release audit. The extracted ELF symbol-version
requirements require the host glibc to provide at least `GLIBC_2.35` on Linux ARM64
and at least `GLIBC_2.35` on Linux x86_64. Windows includes the matching winpthread
runtime; iconv is disabled. macOS uses thin Mach-O files with loader-relative dependencies.
