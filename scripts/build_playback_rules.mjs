#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-only
// Optional development tool. Android builds consume the checked-in validated assets.
import { readFile, writeFile } from 'node:fs/promises';
import { createHash } from 'node:crypto';
import { createRequire } from 'node:module';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';
import { Transform } from 'node:stream';

const repository = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const sources = path.join(repository, 'core/rules/source');
const assets = path.join(repository, 'core/src/main/assets/rules');
const arguments_ = process.argv.slice(2);
const check = arguments_.includes('--check');
const rebuildBuffer = arguments_.includes('--buffer');
let tooling = path.join(sources, 'tooling');
for (let i = 0; i < arguments_.length; i++) {
  const argument = arguments_[i];
  if (argument === '--tooling-dir') {
    if (!arguments_[i + 1]) throw new Error('--tooling-dir requires a directory');
    tooling = path.resolve(arguments_[++i]);
  } else if (!['--check', '--buffer'].includes(argument)) {
    throw new Error(`Unknown argument: ${argument}`);
  }
}

// Explicit playback-only allowlist. No account persistence, business server or UI.
const modules = [
  ['crypto', 'crypto.js'], ['zlib', 'zlib.js'],
  ['passport-sign', 'passport-sign.js'], ['playback-v5-sign', 'playback-v5-sign.js'],
  ['playback-v5-carrier', 'playback-v5-carrier.js'],
  ['playback-v5-constants.json', 'playback-v5-constants.json', 'json'],
  ['mobile-playback-v5', 'mobile-playback-v5.js'],
  ['single-playback-profile', 'single-playback-profile.js'],
  ['single-registered-profile', 'single-registered-profile.js'],
  ['network-diagnostic', 'network-diagnostic.js'],
  ['device-pure', 'device-pure.js'], ['model-pure', 'model-pure.js'],
  ['official-playback', 'official-playback.js'],
  ['official-signing-vectors', 'official-signing-vectors.json', 'json'],
  ['resolver', 'resolver.js'],
];
const sha256 = bytes => createHash('sha256').update(bytes).digest('hex');
const sourceSha256 = {};
async function source(name) {
  const bytes = await readFile(path.join(sources, name));
  sourceSha256[name] = sha256(bytes);
  return bytes.toString('utf8');
}
async function output(name, text) {
  const target = path.join(assets, name);
  if (check) {
    if (!(await readFile(target)).equals(Buffer.from(text))) throw new Error(`Stale rules asset: ${name}`);
  } else await writeFile(target, text);
}

// Preserve the historical source-credit header verbatim, so the migration output
// is byte-identical to v2@dbe3517. That comment is not a build-time path dependency.
let bundle = "// Generated playback-only bundle; do not edit.\n// V5/signing sources: webos/service (GPL-3.0-only portions; see THIRD_PARTY_NOTICES.md).\n(function(){'use strict';var factories=Object.create(null),cache=Object.create(null);\n";
bundle += await source('buffer-compat.js');
for (const [name, file, type] of modules) {
  let body = await source(file);
  if (type === 'json') { JSON.parse(body); body = `module.exports=${body};`; }
  bundle += `factories[${JSON.stringify(name)}]=function(module,exports,require){\n${body}\n};\n`;
}
bundle += "function require(name){if(name.slice(0,2)==='./')name=name.slice(2);if(name==='buffer')return {Buffer:Buffer};if(cache[name])return cache[name].exports;if(!factories[name])throw new Error('module unavailable');var m={exports:{}};cache[name]=m;factories[name](m,m.exports,require);return m.exports;}return require('resolver');})()";
new vm.Script(bundle, { filename: 'resolver.js' });
await output('resolver.js', bundle);

if (rebuildBuffer) {
  const require = createRequire(path.join(tooling, 'package.json'));
  const browserify = require('browserify');
  const babel = require('@babel/core');
  const pins = JSON.parse(await source('tooling/package.json')).dependencies;
  for (const [name, version] of Object.entries(pins)) {
    const actual = require(`${name}/package.json`).version;
    if (actual !== version) throw new Error(`Tool version mismatch: ${name}: ${actual}, expected ${version}`);
  }
  const bundler = browserify(require.resolve('buffer/'), { standalone: 'buffer' });
  const rows = [];
  // Browserify otherwise sorts absolute paths. Normalize its four pinned modules
  // before labels are assigned, so /tmp symlinks and checkout paths cannot alter bytes.
  bundler.pipeline.get('sort').push(new Transform({
    objectMode: true,
    transform(row, encoding, done) { rows.push(row); done(); },
    flush(done) {
      try {
        if (rows.length !== 4) throw new Error('Unexpected Buffer module graph');
        const index = row => {
          const file = row.file.replaceAll('\\', '/');
          return row.entry ? 4 : file.endsWith('/base64-js/index.js') ? 1 : file.includes('/browserify/node_modules/buffer/') ? 2 : file.endsWith('/ieee754/index.js') ? 3 : 0;
        };
        const replacement = new Map(rows.map(row => [row.index, index(row)]));
        if (new Set(replacement.values()).size !== 4 || [...replacement.values()].includes(0)) throw new Error('Unexpected Buffer module identity');
        for (const row of rows) {
          row.index = replacement.get(row.index);
          row.indexDeps = Object.fromEntries(Object.entries(row.indexDeps).map(([name, old]) => [name, replacement.get(old)]));
        }
        for (const row of rows.sort((left, right) => left.index - right.index)) this.push(row);
        done();
      } catch (error) { done(error); }
    },
  }));
  const raw = await new Promise((resolve, reject) => bundler.bundle((error, bytes) => error ? reject(error) : resolve(bytes.toString('utf8'))));
  const transformed = babel.transformSync(raw, {
    babelrc: false, configFile: false, comments: true, compact: false,
    plugins: ['classes', 'template-literals', 'block-scoping'].map(name => require.resolve(`@babel/plugin-transform-${name}`)),
  }).code;
  new vm.Script(transformed, { filename: 'buffer.js' });
  await output('vendor/buffer.js', transformed);
}

await source('README.md');
await source('tooling/package.json');
await source('tooling/package-lock.json');
const provenancePath = path.join(assets, 'provenance.json');
const provenance = JSON.parse(await readFile(provenancePath, 'utf8'));
provenance.resolver.source = 'core/rules/source/';
provenance.resolver.baselineSource = 'v2@dbe3517:core/internal/jsresolver/resolver.js';
provenance.resolver.generator = 'scripts/build_playback_rules.mjs';
provenance.resolver.sourceSha256 = Object.fromEntries(Object.entries(sourceSha256).sort(([left], [right]) => left.localeCompare(right, 'en')));
provenance.buffer.build.tooling = 'core/rules/source/tooling/package-lock.json';
provenance.buffer.build.command = 'node scripts/build_playback_rules.mjs --buffer --check';
for (const name of Object.keys(provenance.sha256)) {
  const digest = sha256(await readFile(path.join(assets, name)));
  if (check && digest !== provenance.sha256[name]) throw new Error(`Rules provenance mismatch: ${name}`);
  provenance.sha256[name] = digest;
}
const encoded = JSON.stringify(provenance, null, 2) + '\n';
if (check) {
  if (encoded !== await readFile(provenancePath, 'utf8')) throw new Error('Stale rules provenance; rebuild the playback rules');
} else await writeFile(provenancePath, encoded);
console.log(`${check ? 'Verified' : 'Built'} ${modules.length} playback modules (${Buffer.byteLength(bundle)} bytes)${rebuildBuffer ? ' and pinned Rhino Buffer' : ''}`);
