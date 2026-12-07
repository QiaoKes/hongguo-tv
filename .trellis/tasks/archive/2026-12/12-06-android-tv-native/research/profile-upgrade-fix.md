# Android signed-profile upgrade verification

Date: 2026-12-07. Scope: same-signature TV 0.2.204/154 → native 0.2.205/155 migration. The root session owns device/Gradle execution; this reviewer changed only the rule verifier and its Android regression tests. Raw private snapshots, probe source/DEX and one-off desktop checks remain outside the repository in the external `upgrade-probe` directory.

## Observed failure and diagnosis

- Root observed `PROFILE_STATE_REJECTED` on the first native launch. Existing account/library/statistics files remained intact; this failure was separate from unresolved Chromium scalar preferences.
- The old profile state uses the same six keys: `active_verified`, `schema`, `control`, `active`, `previous`, `quarantine`. Go's `quarantine:null` is already accepted by `RuleDiskState.parse`; it is not the cause.
- The stored public signed control has schema1, product/profile match, revision1, protocol1/host_api1, an allowed content-addressed URL, an exact matching 15,326-byte artifact and SHA-256, canonical payload bytes, and a 64-byte signature. Its signed validity period includes the execution date. No account or session values are involved in these checks.
- The reviewer verified the original public control's Ed25519 signature on the desktop JDK: `PUBLIC_CONTROL_SIGNATURE_VALID=true`. The original profile is valid; clearing/quarantining it to complete migration would hide a compatibility defect.
- Root executed a minimal DEX probe reproducing the original `KeyFactory.getInstance("Ed25519")` / `Signature.getInstance("Ed25519")` path on the actual API34 TV AVD. The result was **`JCA_FAILURE=NoSuchAlgorithmException`**. The temporary device probe was removed. This is a root-reported device result, not a reviewer device call.
- `SignedRuleVerifier` previously caught that provider failure and emitted the same `SIGNED_CONTROL_REJECTED` as an invalid signature. JVM-only tests did not expose the Android provider difference.

## Fix and unchanged trust contract

`SignedRuleVerifier.verify` now uses the already included Bouncy Castle lightweight `Ed25519Signer` and `Ed25519PublicKeyParameters`. It does not register or replace a global JCA provider and adds no dependency. The pinned raw public key and exact signature input are unchanged. All canonical JSON, product/schema, bounded payload/signature/artifact, URL, protocol/host API, issue/expiry, revision and rollback checks remain in force. No old file is deleted or rewritten by this change.

## Regression and acceptance boundary

`RuleTrustAndroidTest` adds two API/device tests:

1. Verify a fixed canonical control signed independently with public RFC8032 test key1; reject signature and payload bit flips; accept a previously stored expired control while rejecting the same control as an incoming update.
2. Restore a legacy signed state with `quarantine:null` without network, preserve control/active revision and the verified flag, load the signed artifact, and assert original state/artifact bytes remain unchanged.

The vector contains only a synthetic module and public test key/signature. It is unrelated to the real update signing secret and does not embed the raw upgrade snapshot.

Reviewer static/format checks passed. Gradle, lint, Android execution, signed reinstallation and final migration retry are **pending root execution**. Existing JVM trust tests also exercise valid JDK-generated Ed25519 signatures against the new verifier and retain invalid signature, wrong product, expiry, rollback/high-water and quarantine coverage; their rerun is required before the fix is accepted.
