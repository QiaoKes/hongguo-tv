> Scope update (2026-12-07): the user subsequently chose default4K60, disableable, effective on next app restart. The active PRD/design now propose one default-ON high-resolution permission and omit independent high refresh. Earlier two-switch recommendations below are research alternatives only, not the current implementation contract.

# Research: Current UI display geometry and settings ownership

- Query: How does the native TV UI choose its logical viewport, scale, buffers and refresh rate today; where can two default-off display preferences fit with minimum migration cost?
- Scope: internal; product code and existing Android contracts only. Official Android capability/API research belongs to the parent session.
- Date: 2026-12-07
- Task: `.trellis/tasks/12-07-tv-display-options` (planning only)

## Findings

### 1. Current rendering is native Compose, with no app-requested resolution or refresh mode

`app/src/main/kotlin/rocks/aston/hongguotv/MainActivity.kt:45–54` makes the activity edge-to-edge, keeps the screen on and hides system bars. `:65–83` calls normal `ComponentActivity.setContent { AppRoot(...) }`. There is no custom GL/UI framebuffer or WebView layer in this entry point.

`app/src/main/AndroidManifest.xml:9–15` selects a standard Activity/application theme and handles keyboard, orientation, screenSize and smallestScreenSize changes. `app/src/main/res/values/styles.xml:2–11` supplies fullscreen/colors/font; it does not select display resolution or refresh rate. The manifest does not currently handle `density` changes explicitly. `MainActivity.kt:106–115` forwards foreground changes to playback and refreshes install permission; there is no display listener or display policy lifecycle owner.

A targeted source search over `app/src`, `core/src/main/kotlin`, `feature/src/main`, the three manifests and Android tests found **no** `preferredDisplayModeId`, `preferredRefreshRate`, `preferredMinDisplayRefreshRate`, `preferredMaxDisplayRefreshRate`, `setFrameRate`, `supportedModes`, `DisplayManager`, `currentWindowMetrics`, `setFixedSize`, `setDefaultBufferSize` or density override. The only matching 1920-width reference was the Theme comment described below. No app-coded 1080p cap or explicit 4K UI buffer request was found. This is a source-negative finding, not proof of what a given TV compositor allocates.

**Conclusion:** current application behavior follows the Android window/display configuration. The actual UI buffer resolution, panel/HDMI mode and compositor scaling remain device facts to measure. A reported 3840×2160 display mode alone does not establish a 3840×2160 Compose buffer.

**Parent coordination update (official API research):** the parent verified that `Display.Mode.getPhysicalWidth/getPhysicalHeight` documentation explicitly allows a physical4K mode while app UI is rendered at1080p and then upscaled. `preferredDisplayModeId` is a preference the system may ignore. Android12 TV introduced platform4K UI capability, but this does not guarantee that a given Android14+ device grants a4K Compose buffer. Therefore the proposed first switch is permission to request a supported display mode up to4K while preserving logical geometry. If actual UI buffer measurement remains1080p, report it internally as not effective/unsupported. Do not substitute a density override or graphics-layer enlargement for actual higher-resolution rendering. The parent owns the precise official citations in its external research artifact.

### 2. “960 reference” is a documented baseline, not a fixed production viewport

`core/src/main/kotlin/rocks/aston/hongguotv/core/designsystem/Theme.kt:35–43` defines `TvLayout(viewportWidth, scale)`:

- `dp(value)` and `sp(value)` multiply by `scale` only.
- Catalog columns: `viewportWidth > 1400 ? 7 : 5`.
- Actor/related/follow grids also change at 1080 or 1400 logical width.

`Theme.kt:53–55` documents the baseline **1920×1080 at density320 => 960×540dp**; a 200dp rail is400px there. `HongguoTheme` defaults `referenceViewportWidth` to `LocalConfiguration.current.screenWidthDp` and `tokenScale` to1f (`Theme.kt:59–68`). It provides no `LocalDensity` override. `tvDp`/`tvSp` simply delegate to that layout (`:93–94`).

The only production call is `app/src/main/kotlin/rocks/aston/hongguotv/AppRoot.kt:47–51`, which passes **only locale**, leaving both defaults. Tests sometimes pass960/1280/640 explicitly; those test fixtures do not fix the production viewport. Example: `feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/settings/SettingsLicenseFocusTest.kt:31–35` uses960.

Consequences (arithmetic illustrations, not observed device modes):

| Actual UI buffer and app density | Logical width | Current behavior |
| --- | --- | --- |
| 1920px at2px/dp (320dpi) | 960dp | Existing documented TV baseline |
| 3840px at4px/dp (640dpi) | 960dp | Same logical geometry; native text/vector rasterization can use more pixels if this is the actual UI buffer |
| 3840px at2px/dp (320dpi) | 1920dp | Current breakpoints change; rail occupies a smaller fraction and grids gain columns |
| 1920px UI buffer composited to a3840px display | Device-dependent dp | Merely selecting the output mode does not add UI detail |

The sidebar width is directly200dp or104dp (`app/src/main/kotlin/rocks/aston/hongguotv/AppSidebar.kt:145–150`), and its icon/text are native painter/Text calls (`:158–159`). Raising the logical viewport without compensating geometry therefore changes the visual layout. This would violate the requested parity if presented as a sharpening switch.

**Do not implement 4K UI by setting `referenceViewportWidth=3840`, changing every `tvDp`, or applying `graphicsLayer.scaleX/scaleY`:** the first changes breakpoints, and pixel enlargement does not establish a higher-resolution source buffer.

### 3. Geometry sources are partly centralized, but not exclusively in `LocalTvLayout`

The centralized layout makes a controlled adaptation possible, but a `referenceViewportWidth` override alone would not preserve every modal:

- `app/src/main/kotlin/rocks/aston/hongguotv/AppRoot.kt:111–113`: drawer switches to full logical width at <=800; otherwise320 tokens.
- `feature/src/main/kotlin/rocks/aston/hongguotv/feature/discover/SearchRoute.kt:204`: modal maximum height reads `LocalConfiguration.screenHeightDp` as well as layout width.
- `feature/src/main/kotlin/rocks/aston/hongguotv/feature/discover/DiscoveryRoute.kt:92`: dialog width/height uses raw `LocalConfiguration.screenWidthDp/screenHeightDp` passed through `tvDp`.
- `feature/src/main/kotlin/rocks/aston/hongguotv/feature/detail/DetailRoute.kt:104`: similar configuration-based dialog sizing.
- `app/src/main/kotlin/rocks/aston/hongguotv/AppSidebar.kt:345`: a rail action width also uses raw configuration width.
- `feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/Danmaku.kt:55–73`: Compose density converts the measured available width/row heights to pixels.

Any future geometry calibration must specify a coherent contract for logical viewport, density and raw configuration users, including separate Compose Dialog windows. The current Theme parameter named `tokenScale` is not a proven 4K adaptation mechanism. Avoid changing it merely because physical display pixels increase.

### 4. Video Surface resolution and UI sharpness have separate owners

`core/src/main/kotlin/rocks/aston/hongguotv/core/playback/MpvSurfaceHost.kt:10–24` owns one `SurfaceView`, sized MATCH_PARENT, and passes the actual holder/frame dimensions into `PlaybackController.attachSurface`. It does not force a fixed buffer size. `feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/SharedPlayerStage.kt:122–124` places the AndroidView between the backdrop and Compose cover/chrome; it is not the Compose UI framebuffer.

The playback contract is explicit: one retained player/controller/client/decoder and one Surface (`.trellis/spec/android/playback-and-media.md:29–35`), separate Surface epochs, and device-specific direct-output policy; the protected direct mode does not set `android-surface-size` (`:34`). New display settings should not alter these paths or claim video upscaling/frame interpolation. If an allowed window mode change causes a real Surface resize/recreation, the existing epoch callbacks must continue to own the transition.

### 5. Minimal preference change fits the existing model and repository

Files and existing flow:

| File | Existing responsibility |
| --- | --- |
| `core/src/main/kotlin/rocks/aston/hongguotv/core/model/Preferences.kt:30–40` | Android-free `AppPreferences` immutable snapshot; no display fields today |
| `Preferences.kt:42–60` | Narrow `PreferenceChange` variants avoid concurrent lost updates |
| `Preferences.kt:69–78` | `SettingsRepository` StateFlow plus suspend `update(change)` contract |
| `core/src/main/kotlin/rocks/aston/hongguotv/core/data/settings/NativeSettingsRepository.kt:28–39` | Existing global named SharedPreferences `playback`; initializes after migration |
| `NativeSettingsRepository.kt:42–70` | Mutex-protected read/copy update reduction |
| `NativeSettingsRepository.kt:71–93` | Durable commit on IO, preserve unknown settings JSON, emit StateFlow only after commit |
| `NativeSettingsRepository.kt:109–125` | Decode old settings; currently positional `AppPreferences(...)` construction |
| `feature/src/main/kotlin/rocks/aston/hongguotv/feature/settings/SettingsViewModel.kt:24–38` | Exposes same preferences and routes changes to repository |
| `feature/src/main/kotlin/rocks/aston/hongguotv/feature/settings/SettingsRoute.kt:45–89` | Lazy keyed setting cards in a single page |
| `SettingsRoute.kt:180–183` | Reusable existing toggle uses one TV button and stable focus key |

Recommendation for minimum scope:

1. Add one appended `display: DisplayPreferences = DisplayPreferences()` property to `AppPreferences`, where `DisplayPreferences(highResolutionUi: Boolean = false, highRefreshRate: Boolean = false)` is Android-free. Two appended Boolean fields directly on `AppPreferences` are also technically sufficient; the small group gives both settings one owner without creating a module/service framework. Do not insert fields mid-constructor without fixing positional construction at repository decode.
2. Add two narrow `PreferenceChange` variants, e.g. `HighResolutionUi(enabled)` and `HighRefreshRate(enabled)`; retain `SettingsRepository` interface itself.
3. Persist two new uniquely named booleans in the existing `playback` SharedPreferences, e.g. `highResolutionUi` and `highRefreshRate`. Missing keys decode tofalse. No legacy import/schema rewrite/DataStore migration is needed. Keep decoder storage (`AppContainer.kt:63–68`, separate `hongguo_mpv_playback`) untouched.
4. These are global device/application preferences, not account data. Save only user intent, not enumerated Android mode IDs, selected hardware capabilities or a claim that the request succeeded. Device output modes can change independently; recompute effective state when the activity/display becomes current.
5. Preserve the existing mutex, IO commit failure and post-commit publication semantics. `NativeSettingsRepository.kt:72–89` already preserves unrecognized JSON fields and writes unrelated keys narrowly. New switch writes must do the same.

### 6. Settings UI can reuse current controls with no extra explanatory copy

Insert two stable-key items near the general presentation settings, for example following language (`SettingsRoute.kt:79–84`) and before video playback-specific options. Proposed concise Chinese labels: **高清界面**, **高刷新率**. Do not label a request as “4K120” or add an explanatory status paragraph implying it has taken effect.

`SettingsToggle` currently requires a non-null `descriptionKey` (`SettingsRoute.kt:181–182`), but `SettingsCard` already accepts `description: String?` and skips blank/null text (`:163–167`). The smallest UI helper change is making `SettingsToggle.descriptionKey` nullable and passing null for these two rows. Existing toggle button text is already localized as “已开启/已关闭” (`core/src/main/assets/designsystem/locales/zh-CN.json:494–495`; Traditional/Japanese catalogs have the same keys). Add only the two labels to all three catalogs. Preserve `focusKey = "settings:$titleKey"`, focus geometry and lazy item identities.

A persisted “on” means the user permits the feature. Actual capability/effective resolution/rate belongs in internal diagnostic state. Unsupported hardware needs a truthful application outcome; whether a concise one-time error or a disabled control best fits the chosen Android capability path remains a parent/product decision after official API research. Do not add permanent technical prose or new selection menus.

### 7. Recommended module ownership and interface boundary

| Owner | Responsibility and boundary |
| --- | --- |
| `core/model` | `DisplayPreferences` + narrow changes only; no Android Display/Window classes |
| `core/data/settings` | Read/write compatible default-off flags; no window mutation or mode selection |
| `feature/settings` | Two existing-style setting controls, collect preference state; no direct Activity/Display APIs |
| `app/platform/display` (new small package, not necessarily a Gradle module) | One Activity-scoped coordinator observes preferences, lifecycle and current display. It is the sole owner of any mode/frame hints and removal/restoration when off/stopped |
| `core/designsystem` | Preserve logical layout and Theme sizing; only change if actual window/buffer evidence establishes a geometry need |
| `core/playback` | Retain Surface/decoder policy and epochs. Participate only through a narrow contract if official API feasibility proves the video Surface needs separate frame hints |

Minimal platform contract (proposal, not implementation/API commitment): `DisplayPolicy.apply(preferences, observedDisplaySnapshot)` computes one combined request, and `clear()` removes app-owned hints. Keep capabilities/effective result separate from stored settings. One coordinator is essential because “prefer4K” and “prefer120” can conflict on the same display; independent effects racing to assign window mode IDs would be incorrect. Never persist the mode ID. A small pure selector for combined candidates is justified; multiple new repositories or permanent per-feature display managers are not.

`MainActivity.kt:45–83` is the integration owner; `AppRoot.kt:47–51` already collects the same preference StateFlow for Compose. Observe platform preferences at Activity lifecycle ownership rather than letting navigation in/out of Settings install/remove policies. Existing Dialogs create additional windows (e.g. `SettingsRoute.kt:185–190` and `PlayerSupportDialog.kt:43–45`); effective refresh behavior while those windows are foreground needs explicit measurement, not a hint copied ad hoc into each feature.

### 8. Raster resource sharpness limits

Most UI art is scalable: launcher, rail and player icons are XML vectors; `app/src/main/res/drawable/ic_launcher.xml:1–5` contains vector paths; the sidebar uses it via `painterResource` (`AppSidebar.kt:158`). Text is rendered by Compose with system sans (`styles.xml:3`), not prerendered text bitmaps.

Raster inventory (dimensions read with `sips -g pixelWidth -g pixelHeight`; no image editing):

| Resource | Pixels | Risk in a higher-resolution window |
| --- | --- | --- |
| `app/src/main/res/drawable-xhdpi/tv_banner.png` | 320×180 | Launcher banner, not regular in-app UI; upscaling can blur it. Manifest references it at`:10` |
| `feature/src/main/assets/player/emoji/20.webp` | 120×120 (sample only) | Inline emoji displayed at1.25em; `Danmaku.kt:39–44`, settings preview `SettingsRoute.kt:236`. At large danmaku scale/higher pixel density some bitmap enlargement is possible. Other53 assets were inventoried but not individually dimension-verified |
| `feature/src/main/assets/player/support/support-wechat.png` | 828×1124 | Can enlarge on a true4K app window; current dialog preserves source aspect ratio (`PlayerSupportDialog.kt:47–49,68–69`) |
| `feature/src/main/assets/player/support/support-alipay.png` | 1708×2560 | Higher source detail than WeChat asset; still finite raster data |
| Generated phone/account QR PNG | default280×280; SMS240×240 | `core/data/input/QrImages.kt:15–18`; explicit SMS240 at `core/data/account/AccountProtocol.kt:92`. Can be enlarged by UI, including account enlarged QR380dp (`AccountRoute.kt:197`) |
| Remote covers/avatars/QR | Unknown upstream dimensions | Native `AsyncImage` does not add detail absent in upstream data |

`core/designsystem/Posters.kt:122–128` passes the source cover URL to Coil `AsyncImage`, fill-size/Crop and fallback, with no fixed1080 image request. No custom global `ImageLoader`, `ImageRequest.Builder.size`, or `Size.ORIGINAL` clamp was found in `app/core/feature` source. This does **not** verify Coil's resolved decode size or remote source quality on a4K target. Avoid eagerly decoding every cover at4K; the target poster pixel size is much smaller than the screen. The existing network cover URL should not be rewritten to invent high-resolution variants without protocol verification.

## Necessary minimum validation if implementation is later approved

Keep validation bounded and relevant to these changes, not a repeated full migration cycle:

1. One focused storage test for absent-key false defaults, independent switch writes/restart, unrelated old settings/unknown JSON retained. Existing storage test scaffold is `core/src/androidTest/.../NativeSettingsRepositoryTest.kt:20–63`.
2. Pure selector cases for combined resolution/rate constraints and no usable preferred candidate. Use official behavior/capability data from the parent research; do not fabricate an Android mode guarantee.
3. One same-device before/after measurement: physical mode, window bounds, effective density, logical viewport, **actual UI layer/buffer size** and video Surface dimensions. Record both requested and observed mode/rate; a Settings boolean or display's advertised120Hz is insufficient.
4. One visual/focus check of Settings plus a grid and player/dialog at unchanged logical geometry: controls/text size, original columns, complete decimal+万 glyph, rail/dialog focus and Back. No whole-tab repeated testing unless a shared geometry change actually affects them.
5. Toggle on/off, background/resume and one playback resize/mode transition with the existing sole MPV Surface; ensure no crash, decoder duplication, stale Surface event or permanent app hint after off. Actual projector high-refresh/4K verification remains a physical-device item.

## Related specs

- `.trellis/spec/android/index.md:15–23,28–34`: module direction, owner boundaries, real evidence vs compile/emulator limits.
- `.trellis/spec/android/data-and-upgrade.md:5,13,26,32`: preserve compatible stores/schema, narrow suspend updates, unknown fields and native preference authority.
- `.trellis/spec/android/navigation-and-focus.md:39,55,147`: viewport changes must not steal focus; low-height controls remain reachable; intrinsic TV control sizing.
- `.trellis/spec/android/playback-and-media.md:29–35,39–40`: single Surface/decoder, C3 direct-output rules, overlay ownership and complete count glyphs.
- `.trellis/workflow.md:158–166,363–390`: planning approval is distinct from implementation; persist research under this task.

## External references

Parent session owns the current official Android references and independently verified `Display.Mode.getPhysicalWidth/getPhysicalHeight`, `WindowManager.LayoutParams.preferredDisplayModeId` and Android12 TV4K UI release documentation. Its resulting feasibility boundary is recorded in Findings1 above; exact external citations belong to its external research artifact. Reconcile that full research before choosing actual platform methods. The first switch cannot guarantee4K rendering merely by choosing a4K physical mode.

## Caveats / Not Found

- No product implementation, build, tests, emulator action, display-mode mutation or Git operation performed in this research.
- No task design.md/implement.md existed when inspected; PRD was planning-only. Research-role isolation deliberately did not load implement/check JSONL.
- No `.codegraph/` exists per dispatch; source lookup used rg and numbered reads.
- Source contains no explicit1080 cap, but this does not rule out firmware/system compositor constraints. Current runtime buffer/density/rate and projector HDMI capabilities are unmeasured.
- Bitmap dimensions above are local source properties, not proof of current rendered quality; only emoji20 was dimension-sampled.
- The two preferences and UI rows are low-cost. Reliable4K UI depends on an actual supported app-buffer path and stable geometry; high-refresh display selection must be coordinated with resolution. Do not promise either from the two switches alone.
