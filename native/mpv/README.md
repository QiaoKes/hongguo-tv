# Retained MPV implementation

This directory contains the Android TV playback backend extracted from `v2@dbe3517`.

* `jni/bridge.cpp` and `jni/media_codec_layout_parser.h` are the existing MIT bridge and bounded, redacted native diagnostic parser. `jni/LICENSE` applies to these files.
* `patches/0001-audiotrack-multi-instance.patch` retains upstream-derived AudioTrack JNI lifetime safety. Attribution remains in the patch.
* `patches/0002-mediacodec-primary-decoder-reuse.patch` retains one healthy primary decoder across compatible direct-Surface source transitions, and demux-only `prefetch-file`. It never creates a second video decoder.
* `mpv_sources.json` pins the builder and all corresponding source archives, commits, hashes and license entry points. Source/relink packaging must preserve these and both patches.
* `binary-pins.json` records upstream archives, client header, JNI toolchain, and the exact baseline APK/library hashes. The baseline arm64 binary includes both retained patches; stock arm64 is not equivalent. armv7/x86_64 retain upstream binaries and do not claim the reuse capability.
* `tests/` contains the native layout-parser suite and the decoder-reuse patch harness. The parser test is standalone C++17. The reuse harness builds against the pinned MPV source tree through the source-rebuild scripts.

Kotlin preserves the native ABI class `rocks.aston.hongguotv.MPVLib`. All native calls/event polling occur on the Android main thread. JNI owns a global Surface reference until MPV terminates; destroying or detaching it before the stop boundary is unsafe.

The direct-output device gate remains exactly Hisense / LASER_MICRO_3DTOF / mt9952 in automatic decode mode. `mediacodec_embed` requires actual `mediacodec` and has no automatic software fallback. Generic devices use the existing Android GLES output. Fit the direct SurfaceView in its parent; never change a valid 1922-pixel decoder buffer or crop.

Generated headers, staged libraries, downloaded archives and corresponding-source build trees are build inputs/outputs and must stay ignored. Rebuild scripts and release source packages are maintained at repository `scripts/`; this directory is the source of truth for their retained native inputs.

Run `python3 native/mpv/tests/run_tests.py` for the standalone suites. The compatibility harness extracts the added header directly from the retained patch and uses real libavcodec contexts; it does not test a reimplemented compatibility model. This suite still does not replace Android TV/C3 playback, optical image and audio-sync verification.
