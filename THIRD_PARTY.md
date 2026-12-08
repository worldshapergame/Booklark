# Third-party software in Booklark

Booklark (AGPL-3.0-or-later) is built with the software below. The app's About screen (library ⋮ menu > About
Booklark) lists every library in the build with its version and licence text, generated at build time by
[licensee](https://github.com/cashapp/licensee), and shows the NOTICE files of the Apache-licensed ones.

## Native code (git submodules in `native/third_party`, and the code they carry)

Firefox Translations and ncnn have submodules of their own; only those the app is built from are checked out
(`python3 scripts/check-native-licenses.py --init`), and each is listed in `native/third_party/licenses.json` with its
licence text, which the About screen shows.

| Component | Licence | Used for |
|---|---|---|
| [CLD2](https://github.com/CLD2Owners/cld2) (Compact Language Detector 2) | Apache-2.0 | telling which language a passage is in, so it is read by the right voice |
| [libarchive](https://github.com/libarchive/libarchive) 3.8.9 | BSD-2-Clause (a few files BSD-3-Clause, public domain, or CC0-1.0 / Apache-2.0) | opening RAR comics (CBR) |
| [eSpeak NG](https://github.com/espeak-ng/espeak-ng) 1.52.0.1 (724808c, as Piper 1.9 uses it) | GPL-3.0-or-later | the phonemes Piper's voices speak from; its data is compiled at build time |
| [Firefox Translations](https://github.com/mozilla/translations), Mozilla's translation engine (Bergamot translator, its `inference` folder only) | MPL-2.0 | translating on the phone |
| [Marian NMT](https://github.com/marian-nmt/marian-dev), Mozilla's fork inside Firefox Translations | MIT (with ExceptionWithCallStack from Microsoft's CNTK, MIT) | running the translation models |
| [SentencePiece](https://github.com/browsermt/sentencepiece) (browsermt's fork), with the Abseil (Apache-2.0), Protocol Buffers lite (BSD-3-Clause), Darts-clone (BSD-3-Clause) and esaxx (MIT) code it carries | Apache-2.0 | cutting text into the pieces the translation models know |
| [intgemm](https://github.com/kpu/intgemm) 1.0 | MIT | 8-bit matrix products on x86 |
| [ruy](https://github.com/google/ruy), with [cpuinfo](https://github.com/pytorch/cpuinfo) (BSD-2-Clause) | Apache-2.0 | matrix products on ARM, and float ones on x86 |
| [simd_utils](https://github.com/JishinMaster/simd_utils) (browsermt's) | BSD-2-Clause | Intel vector code turned into ARM's |
| [ssplit-cpp](https://github.com/browsermt/ssplit-cpp) | Apache-2.0 (its non-breaking prefix lists, LGPL-2.1, are neither used nor shipped) | splitting text into sentences |
| [PCRE2](https://github.com/PCRE2Project/pcre2) 10.49 | BSD-3-Clause WITH PCRE2-exception | the regular expressions ssplit-cpp splits with |
| Code Marian carries: CLI11 (BSD-3-Clause), cnpy, Faiss, mio, phf, spdlog, yaml-cpp and zstr (MIT), Pathie (BSD-2-Clause), half_float (BSD-3-Clause), zlib and sse_mathfun (Zlib) | as named | Marian's options, files and maths |
| [ncnn](https://github.com/Tencent/ncnn) 20261020, by Tencent | BSD-3-Clause (its SIMD maths headers Zlib, a few parts BSD-2-Clause) | running the picture models, on the phone's GPU through Vulkan or on its CPU |
| [glslang](https://github.com/nihui/glslang) (ncnn's copy) | BSD-3-Clause (parts BSD-2-Clause, MIT and Apache-2.0; its Bison-made parser GPL-3.0 with Bison's exception; NVIDIA's notice on its preprocessor) | turning ncnn's GPU shaders into SPIR-V on the phone |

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
| [ONNX Runtime](https://onnxruntime.ai) 1.32.0: its Java classes from Maven Central; its library and JNI library built from source by `native/onnxruntime/build.sh`, with only the operators our models use and without telemetry, from ONNX Runtime and the code it carries (Abseil, RE2, Protocol Buffers, date, Boost.Mp11, nlohmann/json, cpuinfo, GSL, SafeInt, FlatBuffers, ONNX, Eigen, and KleidiAI on arm64) at the commits its 1.32.0 release names | MIT (Eigen MPL-2.0; the others Apache-2.0, BSD, Boost or MIT; all in its third-party notices, which the app shows) | running the on-device voices, text recognition and page flattening |
| [Apache Commons Compress](https://commons.apache.org/proper/commons-compress/) | Apache-2.0 | 7-Zip and tar comics |
| [XZ for Java](https://tukaani.org/xz/java.html) | 0BSD | 7-Zip comics |
| Protocol Buffers (in DataStore) | BSD-3-Clause | settings storage |

## Models in the app

| Component | Licence | Used for |
|---|---|---|
| [Real-ESRGAN](https://github.com/xinntao/Real-ESRGAN) v0.2.5.0 models, by Xintao Wang: realesr-animevideov3 and realesr-general-x4v3 | BSD-3-Clause | making pictures larger (faithful and sharp); turned into ncnn's format at build time by `scripts/real-esrgan-to-ncnn.py` |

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
| [Firefox Translations models](https://github.com/mozilla/firefox-translations-models), by Mozilla | MPL-2.0 | translating on the phone, one pair of languages at a time (about 25 MB each; between two languages other than English, through English) |

Only these licences are accepted by the build: Apache-2.0, MIT, BSD-2-Clause, BSD-3-Clause (also with PCRE2's exception), 0BSD, ISC, Zlib,
MPL-2.0, CC0-1.0, Unlicense, and the GNU AGPL, GPL (v3, or v2 "or later") and LGPL.
