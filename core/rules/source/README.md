# Dynamic playback rule source

These files are the editable playback-only modules retained from `v2@dbe3517`.
They build the optional signed JavaScript repair runtime. The Android application
uses Kotlin for its UI, persistence, fixed playback profiles and native provider
chain. There is no JavaScript business server or WebView UI here.

Run from the repository root, with Node 22 or newer:

```sh
node scripts/build_playback_rules.mjs
node scripts/build_playback_rules.mjs --check
```

The generator uses only Node built-ins and an explicit 15-module allowlist. It
parses the result before writing `core/src/main/assets/rules/resolver.js`, then
records the editable-source hashes in the asset provenance. The initial result is
byte-identical to the old closed bundle. Its historical source-credit comment is
retained verbatim; no old platform directory is read by the generator.

`device-pure.js` and `model-pure.js` retain only the allowlisted protocol and
playback-model functions extracted by the former generator. Their account,
provider-store, desktop and platform-host code was excluded before extraction.
`passport-sign.js` includes the existing standard SM3 host-acceleration hook.
`official-signing-vectors.json` contains the independent synthetic signing values
used by the bundle self-test. `crypto.js` and `zlib.js` call only the six bounded
host primitives; the local CommonJS loader cannot load external modules.

The GPL-3.0-only source attribution follows the original project. In particular,
the V5 signing/profile portions retain their upstream copyright and attribution
in the source headers and the repository third-party notices. The baseline and
file digests are in `core/src/main/assets/rules/provenance.json`.

## Vendored Buffer

Rhino 1.9.2 requires the Buffer adapter's class, template-literal and lexical-block
syntax to be transformed. The untouched package versions are Buffer 6.0.3,
base64-js 1.5.1 and ieee754 1.2.1. Browserify 17.0.1 produces the standalone bundle
and includes its Buffer 5.2.1 global shim under the same shipped MIT license;
the generator fixes module indices before labeling so checkout paths do not
change the output. All four runtime package versions are retained in the lock.
Babel 7.29.17 applies exactly `transform-classes`, `transform-template-literals`
and `transform-block-scoping`, without changing BigInt. Runtime dependency
licenses are shipped beside the Buffer asset. Tool and transitive package URLs,
integrities and exact versions are fixed by `tooling/package-lock.json`.

The tooling is optional for Android builds. To reproduce the Buffer asset:

```sh
npm ci --ignore-scripts --prefix core/rules/source/tooling
node scripts/build_playback_rules.mjs --buffer --check
```

Use `--buffer` without `--check` to intentionally regenerate it. To keep installed
Node packages outside the repository, copy both tooling package files to a
temporary directory, run `npm ci --ignore-scripts` there, then pass
`--tooling-dir /absolute/path/to/that/directory` to the generator. No generated
native code, credential, signing key or live request is needed.

Changes to the host ABI or generated sources must also pass the Kotlin rules
compatibility, sandbox, trust and migration tests. The rule updater independently
checks Ed25519 control signatures, canonical payloads, product/version, hashes,
limits and self-test vectors before atomic activation. Node syntax validation
does not replace Rhino or Android device validation.

## Static signed publication

`.github/workflows/resolver-rules.yml` remains a manual workflow on `main`. It
reproduces the locked assets, runs the Node publisher contract tests, prepares the
requested version, then runs the actual Kotlin rule tests with the candidate
directory in `PLAYBACK_RULE_CANDIDATE_DIR`. `RulePublicationTest` validates the
exact module in Rhino or the native profile interpreter without HTTP and writes
a receipt bound to the candidate descriptor. The test task is rerun so a Gradle
cache hit cannot substitute for candidate validation.

`scripts/publish_playback_rules.mjs` has separate `prepare`, `sign` and `verify`
commands. Node's OpenSSL-backed `crypto` supplies Ed25519 and SHA256. Only `sign`
reads `PLAYBACK_RESOLVER_SIGNING_SEED`; the derived public key must match the
application trust anchor. The seed is never written to the prepared directory,
publication artifact or console. The final directory contains only the signed
manifest and the content-addressed module, and only these files are copied to
the public distribution repository.

The wire protocol is unchanged: canonical JSON with Go-compatible escaping,
base64 `payload`/`signature`, schema/protocol/host API 1, separate JS/profile
products and roots, safe positive integer revisions, at most 30 days' lifetime,
and `module:null` for a disabled control. Previous signed controls retain their
revision after expiry. Every update, including disable and re-enable, requires
a strictly larger revision. A changed hash cannot reuse the preceding module
version. Local size/hash checks precede signing and repeat before copying.

Before the final commit the workflow refreshes the public branch and rechecks
the transition against its latest signed control. It never rebases a prepared
control over a newer remote revision; a concurrent non-fast-forward push fails
and requires a fresh run. Editing this workflow does not itself publish rules.
