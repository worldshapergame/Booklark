# Third-party software in Booklark

Booklark (AGPL-3.0-or-later) is built with the software below. The app's About screen (library ⋮ menu > About
Booklark) lists every library in the build with its version and licence text, generated at build time by
[licensee](https://github.com/cashapp/licensee), and shows the NOTICE files of the Apache-licensed ones.

## Native code (git submodules in `native/third_party`)

| Component | Licence | Used for |
|---|---|---|
| [CLD2](https://github.com/CLD2Owners/cld2) (Compact Language Detector 2) | Apache-2.0 | telling which language a passage is in, so it is read by the right voice |
| [libarchive](https://github.com/libarchive/libarchive) 3.8.9 | BSD-2-Clause (a few files BSD-3-Clause, public domain, or CC0-1.0 / Apache-2.0) | opening RAR comics (CBR) |
| [eSpeak NG](https://github.com/espeak-ng/espeak-ng) 1.52.0.1 (724808c, as Piper 1.9 uses it) | GPL-3.0-or-later | the phonemes Piper's voices speak from; its data is compiled at build time |

`native/third_party/licenses.json` records each one's commit and licence; `scripts/check-native-licenses.py` checks it.

## Libraries

| Component | Licence | Used for |
|---|---|---|
| [MuPDF](https://mupdf.com) (fitz) | AGPL-3.0 | opening and drawing PDF, EPUB, MOBI, FB2, XPS, CBZ and images |
| AndroidX, Jetpack Compose, Room, DataStore, WorkManager, Media3 | Apache-2.0 | the app itself |
| Kotlin, kotlinx.coroutines, kotlinx.serialization | Apache-2.0 | the app itself |
| [Coil](https://coil-kt.github.io/coil/) | Apache-2.0 | covers |
| [OkHttp](https://square.github.io/okhttp/) | Apache-2.0 | network |
| [LuaJ](https://github.com/luaj/luaj) 3.0.1 | MIT | running mods |
| [ONNX Runtime](https://onnxruntime.ai) 1.32.0 | MIT (its third-party notices are in the app) | running the on-device voices; its telemetry is switched off |
| [Apache Commons Compress](https://commons.apache.org/proper/commons-compress/) | Apache-2.0 | 7-Zip and tar comics |
| [XZ for Java](https://tukaani.org/xz/java.html) | 0BSD | 7-Zip comics |
| Protocol Buffers (in DataStore) | BSD-3-Clause | settings storage |

## Code the app follows

| Component | Licence | Used for |
|---|---|---|
| [Supertonic](https://github.com/supertone-inc/supertonic) reference code, by Supertone | MIT | how Supertonic's models are run |
| [Piper](https://github.com/OHF-Voice/piper1-gpl) 1.9.0, by the Open Home Foundation | GPL-3.0-or-later | how Piper's voices are run (phonemes to ids, the model's inputs), rewritten in Kotlin |

## Downloaded only when you choose to

| Component | Licence | Used for |
|---|---|---|
| [Supertonic 3](https://huggingface.co/Supertone/supertonic-3), by Supertone | OpenRAIL-M, with use restrictions shown before download | on-device voices in 31 languages |
| [Piper voices](https://huggingface.co/rhasspy/piper-voices) | each its own: only CC0, public domain, CC BY, CC BY-SA, Apache-2.0, MIT, Unlicense or GPL voices are offered, and only when the voice they were finetuned from qualifies too | on-device voices in 40 languages; each voice's makers and data are credited in the app |

Only these licences are accepted by the build: Apache-2.0, MIT, BSD-2-Clause, BSD-3-Clause, 0BSD, ISC, Zlib,
MPL-2.0, CC0-1.0, Unlicense, and the GNU AGPL, GPL (v3, or v2 "or later") and LGPL.
