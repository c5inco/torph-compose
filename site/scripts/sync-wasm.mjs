import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const sourceDir = path.resolve(rootDir, '../web-demo/build/worker');
const targetDir = path.resolve(rootDir, 'public/wasm');

if (process.env.TORPH_SKIP_WASM_SYNC === '1') {
  console.log('[sync-wasm] Skipping Wasm sync (TORPH_SKIP_WASM_SYNC=1)');
  process.exit(0);
}

const requiredFiles = ['gallery.js', 'geist.ttf', 'geist_mono.ttf', 'bitcount_single.ttf'];
const missing = requiredFiles.filter((file) => !fs.existsSync(path.join(sourceDir, file)));

if (missing.length > 0) {
  console.error(
    `[sync-wasm] Missing built Wasm runtime assets in ${sourceDir}: ${missing.join(', ')}\n` +
      'Run `./gradlew :web-demo:workerAssets -PexperimentalWasm=true` (or `build-brief :web-demo:workerAssets -PexperimentalWasm=true`) from the repository root first.',
  );
  process.exit(1);
}

fs.mkdirSync(targetDir, { recursive: true });

// Remove stale synced files (especially old content-hashed .wasm binaries).
for (const existing of fs.readdirSync(targetDir)) {
  fs.rmSync(path.join(targetDir, existing), { force: true, recursive: true });
}

const isRuntimeAsset = (name) =>
  name === 'gallery.js' ||
  name.endsWith('.wasm') ||
  name.endsWith('.ttf') ||
  name.startsWith('OFL-') ||
  name === 'LICENSE' ||
  name === 'NOTICE';

const copied = [];
for (const entry of fs.readdirSync(sourceDir)) {
  if (!isRuntimeAsset(entry)) continue;
  fs.copyFileSync(path.join(sourceDir, entry), path.join(targetDir, entry));
  copied.push(entry);
}

if (!copied.some((name) => name.endsWith('.wasm'))) {
  console.error(`[sync-wasm] No .wasm files found in ${sourceDir}.`);
  process.exit(1);
}

console.log(`[sync-wasm] Synced ${copied.length} runtime assets into public/wasm/`);
