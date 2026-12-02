# Third-party notices

## FFmpeg

This software uses libraries from the FFmpeg project under the GNU Lesser
General Public License version 2.1 or later.

- Project: https://ffmpeg.org/
- License: `native/<platform>/FFmpeg-LGPL-2.1.txt`
- Exact source and build provenance: `native/README.md`
- FFmpeg legal and compliance guidance: https://ffmpeg.org/legal.html

FFmpeg is not owned by the NetMusicCanPlayBili project. The embedded libraries
are dynamically loaded shared libraries and are built without `--enable-gpl`
and without `--enable-nonfree`.

## AV1 patent license

The embedded FFmpeg build implements AV1 decoding. The Alliance for Open Media
Patent License 1.0 is reproduced at
`META-INF/licenses/AOMedia-Patent-License-1.0.txt`.

The patent license contains reciprocity and defensive-termination conditions.
Its inclusion is not a representation that AV1 is free from every third-party
patent claim in every jurisdiction.

## ZXing QR encoder subset

This product includes a QR-encoding-only subset of ZXing Core 3.5.4, Copyright ZXing authors,
under the Apache License 2.0. Original source headers are retained. The only source change
is relocation from com.google.zxing to the private NCPB internal.qr.zxing namespace.
The complete upstream license/third-party notices are in META-INF/licenses/ZXing-3.5.4-LICENSE.txt.
Pinned provenance, the exact source selection and reproduction instructions are under
third_party/zxing-qr-only in the source distribution. The full ZXing core/decoder is test-only.

## Device artwork

Device models and textures by 很可能是会说话的狗 are licensed under the GNU Library General Public License, version 2 only (LGPL-2.0-only). The editable Blockbench projects are in `META-INF/artwork/source/`. The license is in `META-INF/licenses/Device-Art-LGPL-2.0-only.txt`. The game adaptations include moving projector heads, idle and animated textures, and the turntable's lid and tonearm poses. NetMusic supplies the rotating disc from the installed dependency. [Artwork sources and export instructions](https://github.com/zhongbai2333/NetMusicCanPlayBili/tree/master/design/artist-models)
