// Optional artwork maintenance; Gradle builds use committed native resources.
import { createRequire } from 'node:module';
import { readFile, mkdir, writeFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';

const require = createRequire(import.meta.url);
const sharp = require(process.env.HONGGUO_SHARP_MODULE || 'sharp');
const root = new URL('../', import.meta.url);
const file = path => fileURLToPath(new URL(path, root));
const check = process.argv.slice(2).includes('--check');
if (process.argv.slice(2).some(value => value !== '--check')) {
  throw new Error('Usage: node scripts/render_brand_icons.mjs [--check]');
}
const banner = await readFile(file('assets/branding/hongguo-tv-banner.svg'));
const output = file('app/src/main/res/drawable-xhdpi/tv_banner.png');
const rendered = await sharp(banner).resize(320, 180).flatten({ background: '#DB411E' }).png().toBuffer();

// PNG encoders may produce different compressed bytes for identical pixels.
// Preserve the committed bytes when the source still renders the same artwork.
async function pixels(bytes) {
  return sharp(bytes).ensureAlpha().raw().toBuffer({ resolveWithObject: true });
}
let unchanged = false;
try {
  const actual = await pixels(await readFile(output));
  const expected = await pixels(rendered);
  unchanged = actual.info.width === expected.info.width
    && actual.info.height === expected.info.height && actual.data.equals(expected.data);
} catch (error) {
  if (error.code !== 'ENOENT') throw error;
}
if (!unchanged) {
  if (check) throw new Error('Native TV banner differs from its SVG source');
  await mkdir(file('app/src/main/res/drawable-xhdpi'), { recursive: true });
  await writeFile(output, rendered);
}
// Launcher icons are committed Android VectorDrawables with their SVG sources.
// Keep their vector geometry rather than converting them to bitmap resources.
for (const name of ['ic_launcher.xml', 'ic_launcher_round.xml']) {
  await readFile(file(`app/src/main/res/drawable/${name}`));
}
console.log(`Native Android TV banner ${unchanged ? 'verified' : 'generated'}; vector icons retained.`);
