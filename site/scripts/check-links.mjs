import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const siteDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const distDir = path.join(siteDir, 'dist');
const dataDir = path.join(siteDir, 'src/data');

function walkHtmlFiles(dir, out = []) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    if (entry.name === 'pagefind' || entry.name === '_astro' || entry.name === 'wasm') continue;
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      walkHtmlFiles(full, out);
    } else if (entry.isFile() && entry.name.endsWith('.html')) {
      out.push(full);
    }
  }
  return out;
}

function resolveDistTarget(urlPath) {
  const clean = urlPath.replace(/^\/+/, '');
  if (!clean) {
    const rootIndex = path.join(distDir, 'index.html');
    return fs.existsSync(rootIndex) ? rootIndex : null;
  }
  const direct = path.join(distDir, clean);
  if (fs.existsSync(direct) && fs.statSync(direct).isFile()) return direct;
  const asIndex = path.join(distDir, clean, 'index.html');
  if (fs.existsSync(asIndex) && fs.statSync(asIndex).isFile()) return asIndex;
  return null;
}

const errors = [];
const htmlFiles = walkHtmlFiles(distDir);
const idCache = new Map();

function getIdsInHtml(filePath) {
  if (idCache.has(filePath)) return idCache.get(filePath);
  const html = fs.readFileSync(filePath, 'utf8');
  const ids = new Set();
  for (const match of html.matchAll(/\bid="([^"]+)"/g)) {
    ids.add(match[1]);
  }
  idCache.set(filePath, ids);
  return ids;
}

// 1. Verify all internal <a href="/..."> links resolve (and fragment IDs exist when targeting HTML).
for (const file of htmlFiles) {
  const relSource = path.relative(distDir, file);
  const html = fs.readFileSync(file, 'utf8');
  for (const match of html.matchAll(/<a\b[^>]*\bhref="(\/[^"]*)"/g)) {
    const rawHref = match[1];
    if (rawHref.startsWith('//')) continue;
    const [pathAndQuery, hash] = rawHref.split('#');
    const [pathname] = pathAndQuery.split('?');
    const targetFile = resolveDistTarget(pathname);
    if (!targetFile) {
      errors.push(`${relSource}: broken internal link "${rawHref}"`);
      continue;
    }
    if (hash && targetFile.endsWith('.html')) {
      const ids = getIdsInHtml(targetFile);
      if (!ids.has(hash)) {
        errors.push(`${relSource}: broken fragment "#${hash}" in "${rawHref}"`);
      }
    }
  }
}

// 2. Verify all 32 plugins and all 32 gallery demos exist in the built site.
const pluginsData = JSON.parse(fs.readFileSync(path.join(dataDir, 'plugins.json'), 'utf8'));
for (const plugin of pluginsData.plugins) {
  const page = path.join(distDir, 'plugins', plugin.id, 'index.html');
  if (!fs.existsSync(page)) {
    errors.push(`Missing plugin detail page: /plugins/${plugin.id}/`);
  }
}

const demosData = JSON.parse(fs.readFileSync(path.join(dataDir, 'demos.json'), 'utf8'));
const galleryHtmlPath = path.join(distDir, 'gallery/index.html');
const galleryIds = getIdsInHtml(galleryHtmlPath);
for (const demo of demosData.demos) {
  if (!galleryIds.has(demo.id)) {
    errors.push(`Gallery page missing demo tile id="${demo.id}" from demos.json`);
  }
}

// 3. Verify prose-only pages never embed gallery.js or .wasm scripts.
const proseOnlyPages = [
  'getting-started/install/index.html',
  'getting-started/quick-start/index.html',
  'changelog/index.html',
  'migration/index.html',
  'internals/rendering/index.html',
  'internals/benchmarks/index.html',
  'ai-skill/index.html',
];
for (const rel of proseOnlyPages) {
  const full = path.join(distDir, rel);
  if (!fs.existsSync(full)) {
    errors.push(`Expected prose page missing: ${rel}`);
    continue;
  }
  const html = fs.readFileSync(full, 'utf8');
  if (html.includes('gallery.js') || html.includes('.wasm')) {
    errors.push(`Prose-only page ${rel} unexpectedly references Wasm/gallery.js`);
  }
}

// 4. Verify llms.txt and llms-full.txt exist.
for (const name of ['llms.txt', 'llms-full.txt']) {
  if (!fs.existsSync(path.join(distDir, name))) {
    errors.push(`Missing generated AI index: /${name}`);
  }
}

if (errors.length > 0) {
  console.error(`[check-links] Failed with ${errors.length} error(s):\n- ${errors.join('\n- ')}`);
  process.exit(1);
}

console.log(
  `[check-links] Verified ${htmlFiles.length} HTML pages, ${pluginsData.plugins.length} plugin pages, ${demosData.demos.length} gallery tiles, and zero-Wasm prose pages.`,
);
