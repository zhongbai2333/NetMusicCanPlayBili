# Embedded FFmpeg native libraries

> **Hardware-only AV1 bundle:** all six platform directories come from `media-min-v51` as one indivisible bundle.
> AV1 requires the platform hardware backend; an unavailable or failed AV1 backend falls back to H.264 hardware
> or software decoding. No AV1 software decoder and no HEVC decoder are bundled.

- Release: `media-min-v51`
- Repository: <https://github.com/zhongbai2333/FFmpeg>
- Release URL: <https://github.com/zhongbai2333/FFmpeg/releases/tag/media-min-v51>
- Source commit: `8bbc4a88ae9d6681ab032d39dac9130299d23f89`
- Upstream base: `b43823c32ee7dced4a6775a842af9e9360009dd5`
- FFmpeg runtime version (linux-arm64): `git-2026-12-03-8bbc4a8`
- FFmpeg runtime version (linux-x86_64): `git-2026-12-03-8bbc4a8`
- FFmpeg runtime version (macos-arm64): `git-2026-12-03-8bbc4a8`
- FFmpeg runtime version (macos-x86_64): `git-2026-12-03-8bbc4a8`
- FFmpeg runtime version (windows-arm64): `9.1.git`
- FFmpeg runtime version (windows-x86_64): `9.1.git`

| Platform | Asset | SHA-256 |
| --- | --- | --- |
| Linux ARM64 | `ffmpeg-media-linux-arm64.tar.gz` | `feefd8c6133463f73478adc87a2d3950c8bc16d6d47d6f8c5ca3a06a22aff0f2` |
| Linux x86_64 | `ffmpeg-media-linux-x86_64.tar.gz` | `e8c1aebf0ddee02608a937c66dbfa4999f20e508d6a33f234f5ca35d0529da11` |
| macOS ARM64 | `ffmpeg-media-macos-arm64.tar.gz` | `a3de9643009388b90067aa88b561304ba7c1b10794dff1f7be54aa93ed3ce42a` |
| macOS x86_64 | `ffmpeg-media-macos-x86_64.tar.gz` | `81993e0cc8cbfa0630b3ab162b8edd65d2e7fd13fc7932a0bff1fb62439abc15` |
| Windows ARM64 | `ffmpeg-media-windows-arm64.tar.gz` | `cb86bee50055e980f9098d673be535a6a1fab2904982d05f407facc09b16c732` |
| Windows x86_64 | `ffmpeg-media-windows-x86_64.tar.gz` | `286d6a1982a451ee029679b154614f40995982d55ff119da4c0a5d156866a3ae` |

`native/SHA256SUMS` is the authoritative exact extracted-file manifest. Every platform contains the unmodified
`FFmpeg-LGPL-2.1.txt`. The release also carries the FFmpeg corresponding-source archive,
`changes.diff`, `BUILD-PROVENANCE.txt`, and its release-level `SHA256SUMS.txt`.

The libraries are architecture-specific and must not be mixed between releases. Linux dynamically requires the
host libva/libva-drm/libdrm dependency closure recorded by the release audit. The extracted ELF symbol-version
requirements require the host glibc to provide at least `GLIBC_2.35` on Linux ARM64
and at least `GLIBC_2.35` on Linux x86_64. Windows includes the matching winpthread
runtime; iconv is disabled. macOS uses thin Mach-O files with loader-relative dependencies.
