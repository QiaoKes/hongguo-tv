# Player count glyph clipping review

Date: 2026-12-07. Scope: the user's repeated report that the bottom of `万` is cut off in player interaction counts. Reviewer: `check_count_vertical_clip`. Only this research file was written by the reviewer; product/test files were owned by `player_count_vertical_clip`. Root owns all Gradle/device execution.

## Observed defect and minimal fix

The prior width fix kept `231.5万` on one line but did not give its actual Android CJK paragraph enough height. In the original `PlayerAction`, a fixed 69dp button, four-sided 8dp content padding, 28dp icon and 3dp count gap left 22dp for text. On the API34 TV at density2, root's negative-control test measured an allocated 44px against a real paragraph height of 55px at fontScale1.0 and 61px at fontScale1.2. Both old-layout tests failed with vertical overflow. The user crop also shows the bottom cut.

`SharedPlayerStage.kt:265–280` now uses `heightIn(min = tvDp(69))` and explicit horizontal8dp/vertical6dp padding. Text font size19sp, requested line height22sp, weightSemiBold, single-line/no-wrap behavior, shared measured count width, favorite icon/semantics and focus scale/border remain intact. The button can measure its actual content naturally instead of forcing the text back to 44px. `PlayerAction` is internal only to enable same-module Android regression coverage; no public cross-feature contract was added.

## Findings

No blocking product or test issue found in this narrow review. All three interaction actions use the corrected component. Its parent column permits natural height; the three buttons and two12dp gaps remain comfortably inside the measured960×540dp player viewport at the tested font scales. The change does not alter MPV, Surface composition, data/count formatting or click acknowledgement semantics.

`PlayerActionLayoutTest` tests the real button's TextLayoutResult and its captured glyph pixels against a same-size/weight/color reference with generous32sp line height. A semantics-only `231.5万` assertion would have missed the observed issue; these tests fail on the old layout. Pixel thresholds exclude the black/dark button background, require visible reference ink and reject missing ink height/pixels. The second case covers selected color, 1.2 font scale and actual focus acquisition, with overflow checked after focus. Fixed160dp test width deliberately isolates this vertical regression; the earlier dynamic-width logic and actual-page screenshot remain separate acceptance.

## Verification and limits

- Reviewer static inspection and scoped `git diff --check`: passed; no product changes.
- Root-executed old control:2/2failed, `count-unit-old-layout-test.log`, including normal paragraph55px/allocated44px and enlarged paragraph61px/allocated44px.
- Root-executed fixed implementation:2/2passed, `count-unit-fixed-layout-test.log`, API34 TV,22seconds. Reviewer read both logs directly; this is not a second reviewer execution.
- Root's signed rebuild, feature lint and real-page install/screenshot are in progress at review time. The reviewer did not run Gradle, ADB or MCP/device tools. Do not infer the final real-page visual result from the isolated test.
- This is not a review of the entire native migration or arbitrary font scales/other devices.

Before closing, synchronize the existing navigation/playback count contract with natural content height and the actual Android overflow/pixel regression, then record final same-density installed screenshot evidence. A width-only or string-only check cannot prove whole glyphs.

## Root signed-page verification

Root rebuilt signed release plus feature lint successfully, installed over the existing production package without clearing data, and reopened the same real series/episode7. Actual Text nodes for `2.4万` and `240.6万` measured55px high, previously44px. `count-unit-device-fixed-same-series.png` records the complete glyphs. Current upstream counts differ from the earlier231.5万; no fake engagement values were written. Release certificate remained `95c2b35005c057267669380348819c862613c818ca7c75ff8e4ab630748a0281`. Evidence and candidateAPK are outside the repository. This is a focused fix verification, not the final clean-checkout delivery build.
