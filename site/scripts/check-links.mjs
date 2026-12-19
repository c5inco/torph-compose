import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const siteDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const distDir = path.join(siteDir, 'dist');
const dataDir = path.join(siteDir, 'src/data');
const SITE_ORIGIN = 'https://torph-compose.c5inco.dev';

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

function pageUrlPath(filePath) {
  const rel = path.relative(distDir, filePath).replaceAll(path.sep, '/');
  if (rel === 'index.html') return '/';
  if (rel.endsWith('/index.html')) return `/${rel.slice(0, -'index.html'.length)}`;
  return `/${rel}`;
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
const scriptWasmCache = new Map();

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

function scriptReferencesWasm(scriptPath) {
  if (scriptWasmCache.has(scriptPath)) return scriptWasmCache.get(scriptPath);
  const full = resolveDistTarget(scriptPath);
  if (!full) {
    scriptWasmCache.set(scriptPath, false);
    return false;
  }
  const code = fs.readFileSync(full, 'utf8');
  const hasWasm = /\/wasm\/gallery\.js|__torphWasmBase/.test(code);
  scriptWasmCache.set(scriptPath, hasWasm);
  return hasWasm;
}

// 1. Verify ALL internal/relative links and fragment IDs (including same-page anchors).
for (const file of htmlFiles) {
  const relSource = path.relative(distDir, file);
  const baseUrl = new URL(pageUrlPath(file), SITE_ORIGIN);
  const html = fs.readFileSync(file, 'utf8');

  for (const match of html.matchAll(/<a\b[^>]*\bhref="([^"]+)"/g)) {
    const rawHref = match[1].trim();
    if (
      !rawHref ||
      rawHref.startsWith('http://') ||
      rawHref.startsWith('https://') ||
      rawHref.startsWith('mailto:') ||
      rawHref.startsWith('tel:') ||
      rawHref.startsWith('javascript:') ||
      rawHref.startsWith('data:') ||
      rawHref.startsWith('//')
    ) {
      continue;
    }

    let resolved;
    try {
      resolved = new URL(rawHref, baseUrl);
    } catch {
      errors.push(`${relSource}: invalid href "${rawHref}"`);
      continue;
    }
    if (resolved.origin !== SITE_ORIGIN) continue;

    const targetFile = resolveDistTarget(decodeURIComponent(resolved.pathname));
    if (!targetFile) {
      errors.push(`${relSource}: broken internal link "${rawHref}" (resolved ${resolved.pathname})`);
      continue;
    }

    if (resolved.hash && targetFile.endsWith('.html')) {
      let decodedHash = resolved.hash.slice(1);
      try {
        decodedHash = decodeURIComponent(decodedHash);
      } catch {
        // Keep raw hash if malformed percent-encoding.
      }
      const ids = getIdsInHtml(targetFile);
      if (decodedHash && !ids.has(decodedHash)) {
        errors.push(`${relSource}: broken fragment "#${decodedHash}" in "${rawHref}"`);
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

// 3. Verify every prose page (everything except allowed interactive Wasm routes) loads zero Wasm scripts.
const wasmAllowedPages = new Set(['index.html', 'gallery/index.html']);
let proseChecked = 0;
for (const file of htmlFiles) {
  const rel = path.relative(distDir, file).replaceAll(path.sep, '/');
  if (wasmAllowedPages.has(rel)) continue;
  proseChecked++;
  const html = fs.readFileSync(file, 'utf8');
  if (/<script\b[^>]*\bsrc="[^"]*(?:gallery\.js|\/wasm\/)/i.test(html)) {
    errors.push(`Prose page ${rel} directly loads a Wasm script`);
  }
  for (const m of html.matchAll(/<script\b[^>]*\bsrc="(\/_astro\/[^"]+)"/g)) {
    if (scriptReferencesWasm(m[1])) {
      errors.push(`Prose page ${rel} indirectly loads Wasm via ${m[1]}`);
    }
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
  `[check-links] Verified ${htmlFiles.length} HTML pages (${proseChecked} prose-only zero-Wasm), ${pluginsData.plugins.length} plugin pages, and ${demosData.demos.length} gallery tiles.`,
);
