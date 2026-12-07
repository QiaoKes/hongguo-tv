// SPDX-License-Identifier: GPL-3.0-only
import test from 'node:test';
import assert from 'node:assert/strict';
import { createPublicKey, sign } from 'node:crypto';
import { mkdtemp, readFile, writeFile, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { APP_PUBLIC_KEY, policies, canonical, digest, privateKey, verifyEnvelope, signControl, verifyTransition, prepare, signPrepared, verifyPublication } from '../publish_playback_rules.mjs';

// Public RFC 8032 test material. Never uses a release signing key or network.
const seed = Buffer.from('9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60', 'hex');
const key = privateKey(seed);
const trustedKey = Buffer.from('d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a', 'hex');
const now = 1800000000;
const options = { trustedKey, now };
const repository = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
function control(kind = 'js', revision = 1, enabled = true) {
  const policy = policies[kind], sha = 'a'.repeat(64);
  return { schema: 1, product: policy.product, revision, enabled, issued_at: now - 30, expires_at: now + 3600,
    module: enabled ? { version: 'test.1', protocol: 1, host_api: 1, url: `${policy.root}${policy.folder}/${sha}${policy.extension}`, size: 4, sha256: sha } : null };
}
function envelope(payload) {
  return canonical({ payload: payload.toString('base64'), signature: sign(null, payload, key).toString('base64') });
}
async function temporary(run) {
  const directory = await mkdtemp(path.join(os.tmpdir(), 'rule-publish-test-'));
  try { return await run(directory); } finally { await rm(directory, { recursive: true, force: true }); }
}
async function receipt(directory) {
  const bytes = await readFile(path.join(directory, 'candidate.json'));
  await writeFile(path.join(directory, 'validated.json'), canonical({ schema: 1, descriptor_sha256: digest(bytes), validated_by: 'kotlin-rules-runtime' }));
}

test('Node Ed25519 matches RFC 8032 and application anchor matches Kotlin', async () => {
  assert.deepEqual(createPublicKey(key).export({ type: 'spki', format: 'der' }).subarray(-32), trustedKey);
  assert.equal(sign(null, Buffer.alloc(0), key).toString('hex'), 'e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b');
  const kotlin = await readFile(path.join(repository, 'core/src/main/kotlin/rocks/aston/hongguotv/core/rules/SignedRuleVerifier.kt'), 'utf8');
  assert.equal(kotlin.match(/publicKey: ByteArray = "([a-f0-9]{64})"/)[1], APP_PUBLIC_KEY.toString('hex'));
  assert.throws(() => signControl(control(), key), /signing_key_does_not_match_application/);
});

test('canonical JSON retains Go field order and HTML/Unicode escaping', () => {
  assert.equal(canonical({ a: '<>&\u2028\u2029', n: 9007199254740991 }).toString(), '{"a":"\\u003c\\u003e\\u0026\\u2028\\u2029","n":9007199254740991}');
  for (const kind of ['js', 'json']) {
    const value = control(kind);
    assert.deepEqual(verifyEnvelope(signControl(value, key, trustedKey), kind, options), value);
  }
});

test('signature, canonical form, product and exact field contracts reject tampering', () => {
  const value = control(), valid = signControl(value, key, trustedKey);
  const wrongSignature = JSON.parse(valid); wrongSignature.signature = Buffer.alloc(64).toString('base64');
  assert.throws(() => verifyEnvelope(canonical(wrongSignature), 'js', options), /signature_rejected/);
  for (const payload of [Buffer.concat([Buffer.from(' '), canonical(value)]), Buffer.from(JSON.stringify({ ...value, extra: 1 })), Buffer.from(canonical(value).toString().replace('"schema":1', '"schema":1,"schema":1'))]) {
    assert.throws(() => verifyEnvelope(envelope(payload), 'js', options));
  }
  assert.throws(() => verifyEnvelope(valid, 'json', options), /manifest_rejected/);
  const unknownEnvelope = { ...JSON.parse(valid), extra: 1 };
  assert.throws(() => verifyEnvelope(canonical(unknownEnvelope), 'js', options), /unknown_or_missing_field/);
});

test('expired stored controls keep their high-water mark without accepting expired updates', () => {
  const value = { ...control(), issued_at: now - 7200, expires_at: now - 3600 };
  const encoded = signControl(value, key, trustedKey);
  assert.throws(() => verifyEnvelope(encoded, 'js', options), /manifest_expired_or_future/);
  assert.deepEqual(verifyEnvelope(encoded, 'js', { ...options, incoming: false }), value);
  for (const changes of [{ revision: 0 }, { revision: 9007199254740992 }, { issued_at: now + 301 }, { expires_at: now + 31 * 86400 }]) {
    assert.throws(() => verifyEnvelope(signControl({ ...control(), ...changes }, key, trustedKey), 'js', options));
  }
});

test('module limits, allowlisted hosts, protocol and disabled controls match runtime policy', () => {
  for (const kind of ['js', 'json']) {
    const original = control(kind);
    for (const changes of [{ size: 0 }, { size: policies[kind].limit + 1 }, { host_api: 2 }, { protocol: 2 }, { version: "bad'version" }, { url: 'https://evil.example/x' }, { url: original.module.url + '?download=1' }, { url: original.module.url.replace('/main/', '/main/../main/') }]) {
      assert.throws(() => verifyEnvelope(signControl({ ...original, module: { ...original.module, ...changes } }, key, trustedKey), kind, options));
    }
    assert.deepEqual(verifyEnvelope(signControl(control(kind, 2, false), key, trustedKey), kind, options), control(kind, 2, false));
    assert.throws(() => verifyEnvelope(signControl({ ...original, enabled: false }, key, trustedKey), kind, options), /disable_has_module/);
  }
});

test('revision includes disabled controls and changed content requires a new version', () => {
  assert.throws(() => verifyTransition(control(), control()), /control_revision_must_increase/);
  assert.throws(() => verifyTransition(control('js', 4, false), control('js', 3)), /control_revision_must_increase/);
  assert.throws(() => verifyTransition(control(), { ...control('js', 2), module: { ...control().module, sha256: 'b'.repeat(64) } }), /changed_rules_need_new_module_version/);
  verifyTransition(control(), control('js', 2, false));
  verifyTransition(control('js', 2, false), control('js', 3));
});

test('prepared JS/JSON candidates require a Kotlin receipt and cannot change afterward', async () => {
  for (const kind of ['js', 'json']) await temporary(async directory => {
    const prepared = path.join(directory, 'prepared'), output = path.join(directory, 'signed');
    const descriptor = await prepare({ kind, moduleVersion: 'publication-test.1', disable: false, out: prepared });
    assert.equal(descriptor.file, kind === 'js' ? 'module.js' : 'module.json');
    const args = { directory: prepared, revision: 1, out: output, key, trustedKey, now };
    await assert.rejects(signPrepared(args));
    await receipt(prepared);
    const artifactFile = path.join(prepared, descriptor.file), original = await readFile(artifactFile);
    await writeFile(artifactFile, Buffer.concat([original, Buffer.from('\n')]));
    await assert.rejects(signPrepared(args), /candidate_changed_after_validation/);
    await writeFile(artifactFile, original);
    const result = await signPrepared(args);
    assert.equal(result.module.sha256, digest(original));
    const verified = await verifyPublication({ kind, manifest: path.join(output, 'manifest.json'), artifactRoot: output, ...options });
    assert.deepEqual(verified, result);
    await assert.rejects(verifyPublication({ kind, manifest: path.join(output, 'manifest.json'), previous: path.join(output, 'manifest.json'), artifactRoot: output, ...options }), /control_revision_must_increase/);
  });
});

test('disable publication contains no module and emits only a signed high-water control', async () => {
  for (const kind of ['js', 'json']) await temporary(async directory => {
    const prepared = path.join(directory, 'prepared'), out = path.join(directory, 'signed');
    await prepare({ kind, moduleVersion: '', disable: true, out: prepared });
    await receipt(prepared);
    const value = await signPrepared({ directory: prepared, revision: 4, out, key, trustedKey, now });
    assert.equal(value.enabled, false); assert.equal(value.module, null);
    assert.deepEqual(verifyEnvelope(await readFile(path.join(out, 'manifest.json')), kind, options), value);
    assert.deepEqual(await import('node:fs/promises').then(fs => fs.readdir(out)), ['manifest.json']);
  });
});
