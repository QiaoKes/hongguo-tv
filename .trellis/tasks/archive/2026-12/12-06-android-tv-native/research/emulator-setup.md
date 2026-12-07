# Local Android TV emulator setup

Date: 2026-12-06 (Asia/Shanghai).

## Scope and ownership

Only emulator/AVD setup and this evidence file are owned by this subtask. No application sources, build files, APK installs, or app launches are performed here. The unrelated `Pjsk_ModLoader_Test` AVD is preserved.

## Initial inventory

- MCP `mobile_list_available_devices`: no connected local devices.
- MCP `mobile_list_emulators`: only `Pjsk_ModLoader_Test`, stopped.
- Host: Apple Silicon (`arm64`). SDK: `/Users/saki/Library/Android/sdk`.
- Emulator: `36.5.10.0`, build `15081367`.
- `emulator -accel-check`: status `0`, `Hypervisor.Framework OS X Version 26.6`.
- SDK contains a phone `android-35/google_apis/arm64-v8a` image; `android-36/android-tv` initially exists as an empty directory. Neither is an installed Android TV test target.
- Available hardware profiles from `avdmanager list device`: `tv_720p`, `tv_1080p`, `tv_4k`.
- Cached SDK package metadata contains `system-images;android-34;android-tv;arm64-v8a`, revision 3, and API 36 revision 4. API 34 is selected to cover the minimum Android 14 supported version with a host-native ARM64 image.

## Setup commands and status

SDK package mutations were serialized after the root agent's NDK package installer exited.

```sh
/Users/saki/Library/Android/sdk/cmdline-tools/latest/bin/sdkmanager \
  'system-images;android-34;android-tv;arm64-v8a'
```

Result: installer exited `0`. Installed image `source.properties` reports API 34, revision 3, `SystemImage.Abi=arm64-v8a`, `SystemImage.GpuSupport=true`, `SystemImage.TagId=android-tv`.

```sh
printf 'no\n' | /Users/saki/Library/Android/sdk/cmdline-tools/latest/bin/avdmanager \
  create avd --name Hongguo_TV_API34 \
  --package 'system-images;android-34;android-tv;arm64-v8a' \
  --device tv_1080p
```

Result: creator exited `0`. Only the newly created AVD's `config.ini` was updated:

```ini
avd.id=Hongguo_TV_API34
avd.name=Hongguo_TV_API34
avd.ini.displayname=Hongguo TV API 34 (1080p ARM64)
hw.gpu.enabled=yes
hw.gpu.mode=host
hw.initialOrientation=landscape
```

The generated profile uses four ARM64 CPU cores, 2048 MiB RAM, D-pad support, 1920×1080 pixels and 320 dpi. AVD files are outside the repository at `/Users/saki/.android/avd/Hongguo_TV_API34.avd`.

MCP `mobile_start_emulator({"avd":"Hongguo_TV_API34"})` returned `status=ready`, `serial=emulator-5554`, `booted=true`. Subsequent MCP inventory returned:

| Field | Observed value |
| --- | --- |
| MCP device ID | `Hongguo_TV_API34` |
| ADB serial | `emulator-5554` |
| Model | `sdk_google_atv64_arm64` |
| Android | `14` / API `34` |
| CPU ABI | `arm64-v8a` |
| Boot complete | `sys.boot_completed=1` |
| Display | `Physical size: 1920x1080` |
| Build fingerprint | `google/sdk_google_atv64_arm64/emu64a:14/UTT1.240131.001.F1/11825476:user/dev-keys` |

## TV and acceleration verification

ADB `pm list features` includes `android.hardware.type.television`, `android.software.leanback`, and `android.software.leanback_only`. `dumpsys uimode` reports `mCurUiMode=0x24`, the TV type with night mode. `ro.build.characteristics` on this image is `emulator`; TV identity is therefore established by the feature declarations and UI mode rather than assuming that property contains `tv`.

GPU acceleration was verified from the running device, not only from AVD configuration:

- Emulator boot log: `emuglConfig_init: vulkan_mode_selected:host gles_mode_selected:host`.
- Boot log: Vulkan device `Apple M5`, ICD `MoltenVK_icd.json`.
- SurfaceFlinger: `GLES: Google (Apple), Android Emulator OpenGL ES Translator (Apple M5), OpenGL ES 3.0 (4.1 Metal - 90.5)`.
- Generated `hardware-qemu.ini`: `hw.gpu.enabled = true`, `hw.gpu.mode = host`.

CPU acceleration was verified twice: `emulator -accel-check` passed, and a one-second macOS process sample of the running `qemu-system-aarch64` PID 70360 showed `qemu_hvf_cpu_thread_fn` → `hvf_vcpu_exec` and calls into `Hypervisor.framework`. This proves the running AVD uses HVF rather than merely showing host support.

Raw local diagnostics remain outside the repository:

- MCP emulator log: `/Users/saki/.codex/tools/mobile-mcp/logs/Hongguo_TV_API34.log`.
- CPU sample: `/tmp/hongguo-tv-emulator-hvf-sample.txt`.

The first launch reports a missing `default_boot` snapshot and transient ADB-offline boot warnings; cold boot completed successfully. These are not application failures. No app was installed or launched by this environment subtask. The root integration session owns baseline and migrated app installation and UI acceptance.

The installed command-line tools emit a shell integer-test warning and an SDK XML v3/v4 compatibility warning. These are recorded as toolchain warnings; package installation success is not assumed from them.

## Validation limits

The local emulator can validate installation, Android TV UI, D-pad navigation and app lifecycle. It does not establish Vidda C3 Pro decoder behavior, physical Surface direct output, device-specific MPV patches, or real TV hardware decode/prefetch performance. Those remain separate physical-device acceptance items.
