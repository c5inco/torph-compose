import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const sourceDir = path.resolve(rootDir, '../web-demo/build/worker');
const targetDir = path.resolve(rootDir, 'public/wasm');

const requiredFiles = ['gallery.js', 'geist.ttf', 'geist_mono.ttf', 'bitcount_single.ttf'];

const isRuntimeAsset = (name) =>
  name === 'gallery.js' ||
  name.endsWith('.wasm') ||
  name.endsWith('.ttf') ||
  name.startsWith('OFL-') ||
  name === 'LICENSE' ||
  name === 'NOTICE';

function validateBundleDir(dir, label) {
  const missing = requiredFiles.filter((file) => !fs.existsSync(path.join(dir, file)));
  if (missing.length > 0) {
    throw new Error(
      `Missing Wasm runtime assets in ${label} (${dir}): ${missing.join(', ')}\n` +
        'Run `./gradlew :web-demo:workerAssets -PexperimentalWasm=true` (or `build-brief :web-demo:workerAssets -PexperimentalWasm=true`) from the repository root first.',
    );
  }

  const galleryJs = fs.readFileSync(path.join(dir, 'gallery.js'), 'utf8');
  const referencedWasms = [...new Set(galleryJs.match(/\b[a-f0-9]{16,}\.wasm\b/g) ?? [])];
  if (referencedWasms.length === 0) {
    throw new Error(`No content-hashed .wasm references found in ${path.join(dir, 'gallery.js')}.`);
  }
  const missingWasms = referencedWasms.filter((wasm) => !fs.existsSync(path.join(dir, wasm)));
  if (missingWasms.length > 0) {
    throw new Error(
      `Referenced .wasm binary missing in ${label} (${dir}): ${missingWasms.join(', ')}`,
    );
  }

  const files = fs
    .readdirSync(dir, { withFileTypes: true })
    .filter((entry) => entry.isFile() && isRuntimeAsset(entry.name))
    .map((entry) => entry.name)
    .filter((name) => !name.endsWith('.wasm') || referencedWasms.includes(name));

  return { files, referencedWasms };
}

try {
  if (process.env.TORPH_SKIP_WASM_SYNC === '1') {
    const { files } = validateBundleDir(targetDir, 'staged public/wasm');
    console.log(
      `[sync-wasm] Verified ${files.length} pre-staged runtime assets in public/wasm/ (TORPH_SKIP_WASM_SYNC=1)`,
    );
    process.exit(0);
  }

  // Validate source bundle completely before touching targetDir so a partial build never wipes a working bundle.
  const { files } = validateBundleDir(sourceDir, 'web-demo/build/worker');

  fs.mkdirSync(targetDir, { recursive: true });
  for (const existing of fs.readdirSync(targetDir)) {
    fs.rmSync(path.join(targetDir, existing), { force: true, recursive: true });
  }

  for (const name of files) {
    fs.copyFileSync(path.join(sourceDir, name), path.join(targetDir, name));
  }

  console.log(`[sync-wasm] Synced ${files.length} validated runtime assets into public/wasm/`);
} catch (err) {
  console.error(`[sync-wasm] ${err instanceof Error ? err.message : String(err)}`);
  process.exit(1);
}
