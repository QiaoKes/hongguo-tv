# Technical Design

## Architecture and ownership

- `core/network/MobileV5Signatures.kt` owns the MyDouyin query tuning and Medusa wire encoder. Existing common V5 signing remains available for the current profile and ordinary mobile route.
- `core/rules/NativePlaybackProviders.kt` owns registration, identity holders, request construction, exact model extraction, host fallback, Retry-After handling and typed diagnostics.
- `core/rules/NativePlaybackResolver.kt` owns provider order, total/group budgets and provider memory. It must start with tab, then mobile V5, then retained legacy paths.
- `core/src/main/assets/rules/profile.json` and `PlaybackProfile.kt` remain the signed dynamic profile boundary. The built-in profile may be updated only when its source, validation and tests remain compatible with the Android implementation.
- `feature/player/PlayerViewModel.kt` keeps the current failure-stop branch unchanged except for test or diagnostic adjustments required by the protocol migration.

## Request flow

1. Resolve the current request through `video_tab` using the tab identity.
2. On an allowed fallback, resolve ordinary mobile V5 with the V5 identity and the current host policy.
3. On empty HTTP 200 without Retry-After, try the ordinary V5 alternate host, then MyDouyin V5 on its ordered hosts while reusing the same V5 identity.
4. If the recovery contract permits, use the registered tab identity for the bodyless tab recovery request. Do not create a fresh registration for each episode.
5. Continue to legacy and single providers only when the typed fallback matrix allows it.
6. At every response, extract the requested episode exactly and validate business status, model shape, quality and codec compatibility before returning options.

## MyDouyin profile contract

- Query uses the副项目 key order `device_platform, os, ssmix, _rticket, cdid, channel, aid, app_name, version_code, version_name, manifest_version_code, update_version_code, resolution, dpi, device_type, device_brand, language, os_api, os_version, ac, host_abi, dragon_device_type, pv_player, compliance_status, need_personal_recommend, player_so_load, is_android_pad_screen, iid, device_id`.
- Profile values follow the副项目 MyDouyin test contract for protocol shape, while device-specific values that influence fingerprinting are produced from the current identity and deterministic per-device derivation where required.
- Query signing must preserve the MyDouyin `*` encoding behavior and tune the branch before generating `X-Khronos`, `X-Helios`, `X-Medusa` and body `X-SS-STUB`.
- The body is the exact canonical JSON model request compressed with gzip. `X-SS-STUB` hashes the compressed bytes.
- Medusa uses the MyDouyin device fields, float fields, env fields, counter message, license, magic, S-box and final JSON payload. Wire tests must assert structure and deterministic vectors for fixed inputs.

## Identity model

- `tabIdentity` is the anonymous registration used by official tab calls.
- `v5Identity` is the anonymous registration used by ordinary and MyDouyin V5 calls.
- Legacy identities remain separate only where the existing API requires a different registration profile. They may be reused within a bounded resolver attempt and must not refresh on every empty response.
- A failed request must retain its original typed diagnostic. Identity refresh is allowed only where the selected provider contract explicitly requires it and must have a cooldown.

## Fallback matrix

| Failure | Next action |
|---|---|
| `VIDEO_MODEL_EMPTY`, HTTP 200, no Retry-After | Continue the defined V5/MyDouyin recovery chain |
| `VIDEO_TAB_EMPTY`, HTTP 200 | Continue only to the configured mobile/legacy fallback |
| Retry-After or rate limit | Stop this recovery chain and preserve typed failure |
| Business rejection, permission, locked, TLS | Stop this provider group and do not disguise it as empty |
| Missing exact episode or empty quality list | Use the normal source fallback policy with typed failure |
| Transport timeout within budget | Use bounded provider fallback if existing policy allows |
| Healthy response | Return exact requested options and mark provider success |

## Compatibility and rollback

- Keep the existing `PlayerViewModel` failure-stop commit intact.
- Implement protocol changes behind the current provider interfaces so the prior route can be restored by reverting only the protocol commit.
- Preserve old signer/profile code until new vectors and provider tests pass. Do not delete the old fallback before Release and projector validation.
- If MyDouyin requests worsen playback, disable only the new provider branch or profile and retain ordinary V5, legacy and the failure-stop behavior.

## Privacy and security

- Never log device IDs, cookies, signed URLs, Medusa payloads or raw registration bodies.
- Tests use synthetic identities and sanitized fixture responses.
- The dynamic profile remains signature-verified and bounded by `PlaybackProfile.parse`.
