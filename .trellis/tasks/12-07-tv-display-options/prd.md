# Default 4K60 UI with one restart-applied switch

Status: approved for implementation on 2026-12-07. User confirmed “按这个单开关开始实现”. The preceding direction was: “默认4k 60hz吧。简单一些，可以关闭，下次重启生效”. The earlier two-default-off proposal is superseded. Implementation may now activate the reviewed single-switch plan.

## Goal and value

Prefer a supported native high-resolution UI / 4K60 output configuration by default while preserving the current TV layout, focus and MPV behavior. Make it easy to opt out, with every switch change effective at the next full app start. Android TV / Android14+ only.

## Baseline facts and feasibility (before implementation)

- Current application has no display-mode/rate request or app-coded1080p limit: `app/MainActivity.kt:45–83`, `app/AndroidManifest.xml:9–15`, `core/designsystem/Theme.kt:53–68`. Production theme follows configuration width, and changing it can alter breakpoints (`Theme.kt:35–43`). Full paths/anchors: [UI research](research/current-ui-display.md).
- AndroidTV supports4K UI, but physical4K output can still upscale a1080p app buffer. Public mode preferences may be ignored. Actual UI layer/buffer evidence is required; a universal4K guarantee is infeasible. [Official API research](research/android-display-apis.md).
- Existing settings support compatible narrow updates (`core/model/Preferences.kt:30–78`, `core/data/settings/NativeSettingsRepository.kt:42–125`). No new module, library or database is needed.
- Existing MPV has no application video-rate vote; container-fps is diagnostic only. Preserve one Surface/decoder, exact C3 direct-output policy, prefetch and JNI/native pins. [Playback research](research/playback-display-interactions.md).

## Requirements

| ID | Behavior |
| --- | --- |
| R1 | Add one concise “高清界面” setting, enabled by default, including absent-key upgrades. User's latest default4K60 choice replaces the initial default-off request. |
| R2 | At a full app cold-start before a playback presentation exists, enabled requests a supported3840×2160 mode near60Hz (including real59.94Hz). Only actual enumerated modes qualify. No120Hz/high-refresh adaptation or video cadence matching in this simplified proposal. If the4K60 combination is absent/invalid/ignored, retain usable system behavior without forced lower-resolution60Hz or repeated retries. |
| R3 | OFF requests no app-specific resolution/rate and follows the system; it does not forcibly set1080p. Both ON and OFF changes take effect at the next full app restart. Configuration recreation, navigation, pause/resume and playing video do not apply newly saved intent. A concise one-time “重启应用后生效” response communicates the effect boundary. |
| R4 | Preserve visual proportions, existing grid breakpoints, text/font scale, dialog dimensions, focus/Back and layout. No bitmap enlargement, density hack or graphicsLayer scaling counts as native4K. Distinguish physical output, UI buffer, window bounds, density/logical viewport and video Surface in diagnostics/evidence. |
| R5 | Persist only the enabled Boolean in existing device settings using narrow durable update semantics. Keep unrelated settings, unknown fields, account/history and media data unchanged. Do not persist Android mode IDs. |
| R6 | One small Activity window adapter owns the startup request. No runtime mode-selection loop, UI busy/debounce policy, additional refresh control or new diagnostic UI rows. Preserve launch consumption, retained player/Surface epochs, decoder reuse, C3/MEMC and prefetch. No MPV/JNI/ALLM/private APIs. |
| R7 | A saved/requestedON is permission, not achieved4K success. A vendor retaining1080p UI remains unsupported for native4K under public APIs; record it honestly. Do not certify4K from a supported/output mode or compositor-scaled screenshot alone. |

## Acceptance criteria

| ID | Observable result | Requirements |
| --- | --- | --- |
| AC1 | Missing new preference defaultsON, existing settings survive, and independent change persists/restarts without unknown-field loss. | R1,R5 |
| AC2 | Only one new switch exists. Toggle has no immediate display/playback change; after a complete restart OFF follows system and ON makes at most one bounded supported4K60/59.94 request. | R1–R3,R6 |
| AC3 | Pure selection handles absent/invalid/fractional/stale modes, exact4K60 preference, no4K60 fallback, and no120Hz or resolution-downshift request. | R2,R6 |
| AC4 | Same-device measurement distinguishes actual UI layer/buffer from output mode/window screenshot, and verifies unchanged logical geometry/text/grid/dialog/focus. Unsupported or ignored devices remain usable without false success. | R4,R7 |
| AC5 | One cold-start/retained-launch, Settings D-pad/Back, restart and ordinary player pass retains single Surface/decoder, playback/audio and C3 policy. No repeated full migration cycle. | R3,R4,R6 |
| AC6 | Records distinguish emulator checks from pending physical projector4K60/nativeUI/C3/MEMC evidence. Unavailable hardware is explicitly unverified. | R7 |

## Scope and ownership

Root owns model/API freeze, startup window integration, shared window-local restoration, integration/acceptance and bug fixes. Parallel workers own persistence/tests, Settings UI/locales/tests, pure display selection/adapter, and logical viewport tests in disjoint paths. Review is read-only. Keep app→feature/core, feature→core; no new dependencies. After implementation approval, delivery includes APK, source and concise validation/architecture updates.

## Out of scope

Independent high-refresh switch,120Hz/adaptive refresh, video FPS matching/interpolation, live resolution changes, system-wide/root/ADB forced changes, vendor APIs, video resolution/speed/MEMC controls, JNI/native patches, new modules or frameworks, UI redesign and completed migration rework.

## Risks / deferred evidence

The connected projector's physical mode combinations and real application UI buffer have not been measured. Android's public preference can be denied or ineffective for nativeUI; hardware support remains conditional. Higher-resolution UI increases graphics work; no performance claim from enumeration. Actual config/Surface changes use existing ownership/epoch safeguards. The acceleratedAPI34 emulator validates fallback/lifecycle/UI only, not projector4K60/MEMC.

## Planning review status

[Design](design.md), [execution](implement.md), three research notes and curated JSONL contexts are available. The current proposal interprets “简单一些” as replacing the two options with one default-on4K60 permission and omitting independent high refresh. User explicitly approved this one-switch scope and implementation on 2026-12-07; no remaining planning question.

## Projector acceptance continuation — 2026-12-08

The user authorized LAN discovery/install-over and reports permanent startup loading after upgrading the real Hisense Android14 projector from154 to156. Preserve all installed data and make startup reach content or actionable failure; do not mark unverified migration complete. The user additionally explicitly requested retaining the original application launch animation and assigning a new agent to restore it. This resumes already-approved delivery acceptance and baseline UI parity, rather than adding a display feature.
