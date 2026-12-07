#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-only
// Static rule publication only. Ed25519/SHA256 are provided by Node/OpenSSL.
import { createHash, createPrivateKey, createPublicKey, sign, verify } from 'node:crypto';
import { readFile, writeFile, mkdir, readdir, open } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';

const repository = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const assets = path.join(repository, 'core/src/main/assets/rules');
export const APP_PUBLIC_KEY = Buffer.from('3c438a588be5bdfd06832b210265b3961694f9f81063be6d495da22418c8aba0', 'hex');
const PUBLIC_PREFIX = Buffer.from('302a300506032b6570032100', 'hex');
const PRIVATE_PREFIX = Buffer.from('302e020100300506032b657004220420', 'hex');
const MAX_MANIFEST = 8192;
const MAX_REVISION = Number.MAX_SAFE_INTEGER;
const LIFETIME = 30 * 24 * 60 * 60;
export const policies = Object.freeze({
  js: { product: 'hongguo-playback-resolver', root: 'https://raw.githubusercontent.com/aston314/hongguo-tv-releases/main/resolver-js/', folder: 'modules', extension: '.js', limit: 1024 * 1024 },
  json: { product: 'hongguo-playback-profile', root: 'https://raw.githubusercontent.com/aston314/hongguo-tv-releases/main/resolver-profile/', folder: 'profiles', extension: '.json', limit: 256 * 1024 },
});
const require_ = (condition, code) => { if (!condition) throw new Error(code); };
export const digest = bytes => createHash('sha256').update(bytes).digest('hex');
export const canonical = value => Buffer.from(JSON.stringify(value).replace(/[<>&\u2028\u2029]/g, char => `\\u${char.charCodeAt(0).toString(16).padStart(4, '0')}`));
const object = (value, keys) => {
  require_(value !== null && typeof value === 'object' && !Array.isArray(value), 'object_required');
  require_(Object.keys(value).length === keys.length && keys.every(key => Object.hasOwn(value, key)), 'unknown_or_missing_field');
  return value;
};
const integer = value => Number.isSafeInteger(value);
const version = value => typeof value === 'string' && /^[A-Za-z0-9._-]{1,64}$/.test(value);
const hash = value => typeof value === 'string' && /^[a-f0-9]{64}$/.test(value);
const publicKey = raw => { require_(raw.length === 32, 'public_key_size'); return createPublicKey({ key: Buffer.concat([PUBLIC_PREFIX, raw]), format: 'der', type: 'spki' }); };
export function privateKey(seed) {
  require_(seed.length === 32, 'signing_seed_size');
  return createPrivateKey({ key: Buffer.concat([PRIVATE_PREFIX, seed]), format: 'der', type: 'pkcs8' });
}
function base64(value, limit) {
  require_(typeof value === 'string' && value.length <= Math.ceil(limit / 3) * 4 && /^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$/.test(value), 'base64_rejected');
  const bytes = Buffer.from(value, 'base64');
  require_(bytes.length <= limit && bytes.toString('base64') === value, 'base64_rejected');
  return bytes;
}
export async function boundedFile(file, limit) {
  const handle = await open(file, 'r');
  try {
    require_((await handle.stat()).size <= limit, 'file_size_rejected');
    const bytes = Buffer.alloc(limit + 1);
    let size = 0;
    while (size < bytes.length) {
      const found = await handle.read(bytes, size, bytes.length - size, null);
      if (found.bytesRead === 0) break;
      size += found.bytesRead;
    }
    require_(size > 0 && size <= limit, 'file_size_rejected');
    const result = bytes.subarray(0, size);
    require_(Buffer.from(result.toString('utf8')).equals(result), 'file_utf8_rejected');
    return result;
  } finally { await handle.close(); }
}
function allows(kind, raw) {
  if (typeof raw !== 'string') return false;
  try {
    const policy = policies[kind], url = new URL(raw);
    if (!raw.startsWith(policy.root) || url.href !== raw || url.protocol !== 'https:' || url.host !== 'raw.githubusercontent.com' || url.username || url.password || url.search || url.hash || url.pathname.includes('%')) return false;
    return kind === 'js' ? !url.pathname.includes('..') : new RegExp(`^${policy.root.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}profiles/[a-f0-9]{64}\\.json$`).test(raw);
  } catch { return false; }
}
export function verifyEnvelope(bytes, kind, { trustedKey = APP_PUBLIC_KEY, incoming = true, now = Math.floor(Date.now() / 1000) } = {}) {
  const policy = policies[kind]; require_(policy, 'invalid_kind');
  require_(bytes.length > 0 && bytes.length <= MAX_MANIFEST && Buffer.from(bytes.toString('utf8')).equals(bytes), 'manifest_size_or_utf8');
  const envelope = object(JSON.parse(bytes.toString('utf8')), ['payload', 'signature']);
  const payload = base64(envelope.payload, MAX_MANIFEST), signature = base64(envelope.signature, 64);
  require_(signature.length === 64 && verify(null, payload, publicKey(trustedKey), signature), 'signature_rejected');
  const raw = object(JSON.parse(payload.toString('utf8')), ['schema', 'product', 'revision', 'enabled', 'issued_at', 'expires_at', 'module']);
  let module = null;
  if (raw.module !== null) {
    const m = object(raw.module, ['version', 'protocol', 'host_api', 'url', 'size', 'sha256']);
    module = { version: m.version, protocol: m.protocol, host_api: m.host_api, url: m.url, size: m.size, sha256: m.sha256 };
  }
  const control = { schema: raw.schema, product: raw.product, revision: raw.revision, enabled: raw.enabled, issued_at: raw.issued_at, expires_at: raw.expires_at, module };
  require_(canonical(control).equals(payload), 'noncanonical_control');
  require_(control.schema === 1 && control.product === policy.product && integer(control.revision) && control.revision >= 1 && control.revision <= MAX_REVISION && typeof control.enabled === 'boolean', 'manifest_rejected');
  require_(integer(control.issued_at) && integer(control.expires_at) && control.issued_at > 0 && control.expires_at > control.issued_at && control.expires_at - control.issued_at <= LIFETIME, 'manifest_lifetime');
  if (incoming) require_(control.issued_at <= now + 300 && control.expires_at > now, 'manifest_expired_or_future');
  if (!control.enabled) require_(module === null, 'disable_has_module');
  else require_(module !== null && version(module.version) && module.protocol === 1 && module.host_api === 1 && integer(module.size) && module.size >= 1 && module.size <= policy.limit && hash(module.sha256) && allows(kind, module.url), 'module_rejected');
  return control;
}
export function signControl(control, key, trustedKey = APP_PUBLIC_KEY) {
  const derived = createPublicKey(key).export({ format: 'der', type: 'spki' }).subarray(-32);
  require_(derived.equals(trustedKey), 'signing_key_does_not_match_application');
  const payload = canonical(control);
  return canonical({ payload: payload.toString('base64'), signature: sign(null, payload, key).toString('base64') });
}
export function verifyTransition(previous, next) {
  if (!previous) return;
  require_(previous.product === next.product && next.revision > previous.revision, 'control_revision_must_increase');
  require_(!previous.module || !next.module || previous.module.version !== next.module.version || previous.module.sha256 === next.module.sha256, 'changed_rules_need_new_module_version');
}
async function emptyDirectory(directory) {
  await mkdir(directory, { recursive: true });
  require_((await readdir(directory)).length === 0, 'output_directory_must_be_empty');
}
export async function prepare({ kind, moduleVersion, disable, out }) {
  const policy = policies[kind]; require_(policy && typeof disable === 'boolean' && (disable || version(moduleVersion)), 'invalid_preparation_arguments');
  let bytes = null;
  if (!disable) {
    bytes = await boundedFile(path.join(assets, kind === 'js' ? 'resolver.js' : 'profile.json'), policy.limit);
    if (kind === 'js') {
      const provenance = JSON.parse(await readFile(path.join(assets, 'provenance.json'), 'utf8'));
      const needle = `version:'${provenance.resolver.version}'`, source = bytes.toString('utf8');
      require_(source.split(needle).length === 2, 'embedded_module_version_ambiguous');
      bytes = Buffer.from(source.replace(needle, `version:'${moduleVersion}'`));
      new vm.Script(bytes.toString('utf8'), { filename: 'candidate.js' });
    } else JSON.parse(bytes.toString('utf8'));
    require_(bytes.length <= policy.limit, 'candidate_size_rejected');
  }
  const descriptor = { schema: 1, kind, version: moduleVersion, disabled: disable, file: disable ? null : `module${policy.extension}`, sha256: bytes ? digest(bytes) : null, size: bytes?.length ?? 0 };
  await emptyDirectory(out);
  if (bytes) await writeFile(path.join(out, descriptor.file), bytes);
  await writeFile(path.join(out, 'candidate.json'), canonical(descriptor));
  return descriptor;
}
async function prepared(directory) {
  const bytes = await boundedFile(path.join(directory, 'candidate.json'), 4096);
  const descriptor = object(JSON.parse(bytes), ['schema', 'kind', 'version', 'disabled', 'file', 'sha256', 'size']);
  const policy = policies[descriptor.kind];
  require_(canonical(descriptor).equals(bytes) && descriptor.schema === 1 && policy && typeof descriptor.disabled === 'boolean' && (descriptor.disabled || version(descriptor.version)), 'candidate_descriptor_rejected');
  if (descriptor.disabled) require_(descriptor.file === null && descriptor.sha256 === null && descriptor.size === 0, 'disabled_candidate_has_artifact');
  else require_(descriptor.file === `module${policy.extension}` && hash(descriptor.sha256) && integer(descriptor.size) && descriptor.size >= 1 && descriptor.size <= policy.limit, 'candidate_descriptor_rejected');
  const receipt = object(JSON.parse(await boundedFile(path.join(directory, 'validated.json'), 1024)), ['schema', 'descriptor_sha256', 'validated_by']);
  require_(receipt.schema === 1 && receipt.validated_by === 'kotlin-rules-runtime' && receipt.descriptor_sha256 === digest(bytes), 'kotlin_candidate_validation_required');
  const artifact = descriptor.disabled ? null : await boundedFile(path.join(directory, descriptor.file), policy.limit);
  require_(!artifact || artifact.length === descriptor.size && digest(artifact) === descriptor.sha256, 'candidate_changed_after_validation');
  return { descriptor, policy, artifact };
}
export async function signPrepared({ directory, revision, previous, out, key, trustedKey = APP_PUBLIC_KEY, now = Math.floor(Date.now() / 1000) }) {
  require_(integer(revision) && revision >= 1 && revision <= MAX_REVISION, 'invalid_revision');
  const { descriptor, policy, artifact } = await prepared(directory);
  const module = artifact ? { version: descriptor.version, protocol: 1, host_api: 1, url: `${policy.root}${policy.folder}/${descriptor.sha256}${policy.extension}`, size: descriptor.size, sha256: descriptor.sha256 } : null;
  const control = { schema: 1, product: policy.product, revision, enabled: !descriptor.disabled, issued_at: now - 30, expires_at: now + LIFETIME - 30, module };
  const old = previous ? verifyEnvelope(await boundedFile(previous, MAX_MANIFEST), descriptor.kind, { trustedKey, incoming: false, now }) : null;
  verifyTransition(old, control);
  const envelope = signControl(control, key, trustedKey);
  verifyEnvelope(envelope, descriptor.kind, { trustedKey, now });
  await emptyDirectory(out);
  if (artifact) { await mkdir(path.join(out, policy.folder)); await writeFile(path.join(out, policy.folder, descriptor.sha256 + policy.extension), artifact); }
  await writeFile(path.join(out, 'manifest.json'), Buffer.concat([envelope, Buffer.from('\n')]));
  return control;
}
export async function verifyPublication({ kind, manifest, previous, artifactRoot, trustedKey = APP_PUBLIC_KEY, now = Math.floor(Date.now() / 1000) }) {
  const control = verifyEnvelope(await boundedFile(manifest, MAX_MANIFEST), kind, { trustedKey, now });
  const old = previous ? verifyEnvelope(await boundedFile(previous, MAX_MANIFEST), kind, { trustedKey, incoming: false, now }) : null;
  verifyTransition(old, control);
  if (control.module) {
    const policy = policies[kind], bytes = await boundedFile(path.join(artifactRoot, policy.folder, control.module.sha256 + policy.extension), policy.limit);
    require_(bytes.length === control.module.size && digest(bytes) === control.module.sha256 && control.module.url === `${policy.root}${policy.folder}/${control.module.sha256}${policy.extension}`, 'published_artifact_rejected');
  }
  return control;
}
async function main(args) {
  const command = args.shift(), values = {};
  const allowed = command === 'prepare' ? ['kind', 'version', 'disable', 'out'] : command === 'sign' ? ['prepared', 'revision', 'previous', 'out'] : command === 'verify' ? ['kind', 'manifest', 'previous', 'artifact-root'] : [];
  require_(allowed.length, 'command_must_be_prepare_sign_or_verify');
  while (args.length) {
    const flag = args.shift(); require_(flag.startsWith('--') && allowed.includes(flag.slice(2)) && !Object.hasOwn(values, flag.slice(2)) && args.length, 'invalid_command_argument');
    values[flag.slice(2)] = args.shift();
  }
  if (command === 'prepare') {
    require_(values.out && ['true', 'false'].includes(values.disable), 'invalid_preparation_arguments');
    await prepare({ kind: values.kind, moduleVersion: values.version ?? '', disable: values.disable === 'true', out: values.out });
    console.log('Prepared static playback rule candidate; Kotlin validation is required before signing');
  } else if (command === 'sign') {
    require_(values.prepared && values.out && /^[1-9][0-9]{0,15}$/.test(values.revision ?? ''), 'invalid_signing_arguments');
    const encoded = process.env.PLAYBACK_RESOLVER_SIGNING_SEED; delete process.env.PLAYBACK_RESOLVER_SIGNING_SEED;
    const seed = base64(encoded, 32);
    let key;
    try { key = privateKey(seed); } finally { seed.fill(0); }
    const control = await signPrepared({ directory: values.prepared, revision: Number(values.revision), previous: values.previous, out: values.out, key });
    console.log(`Verified resolver control revision=${control.revision} enabled=${control.enabled}`);
  } else {
    require_(values.manifest && values['artifact-root'], 'invalid_verification_arguments');
    const control = await verifyPublication({ kind: values.kind, manifest: values.manifest, previous: values.previous, artifactRoot: values['artifact-root'] });
    console.log(`Verified publication revision=${control.revision} enabled=${control.enabled}`);
  }
}
if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  main(process.argv.slice(2)).catch(() => { console.error('Playback rule publication rejected; check arguments, candidate validation, trust anchor and control revision'); process.exitCode = 1; });
}
