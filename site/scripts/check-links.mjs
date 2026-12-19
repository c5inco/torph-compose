import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const siteDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const distDir = path.join(siteDir, 'dist');
const dataDir = path.join(siteDir, 'src/data');
const SITE_ORIGIN = 'https://torph-compose.c5inco.dev';
const WASM_LOADER_RE = /\/wasm\/gallery\.js|__torphWasmBase/;
const EXPECTED_GALLERY_TILES = 32;
const EXPECTED_PLUGINS = 32;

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

function parseTagAttributes(attrString) {
  const attrs = new Map();
  const re = /([a-zA-Z_:][a-zA-Z0-9_.:-]*)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+)))?/g;
  for (const match of attrString.matchAll(re)) {
    const key = match[1].toLowerCase();
    const value = match[2] ?? match[3] ?? match[4] ?? '';
    if (!attrs.has(key)) attrs.set(key, value);
  }
  return attrs;
}

const errors = [];
const htmlFiles = walkHtmlFiles(distDir);
const idCache = new Map();
const scriptWasmCache = new Map();

function getIdsInHtml(filePath) {
  if (idCache.has(filePath)) return idCache.get(filePath);
  const html = fs.readFileSync(filePath, 'utf8');
  const ids = new Set();
  for (const tagMatch of html.matchAll(/<[a-zA-Z][a-zA-Z0-9:-]*\b([^>]*?)>/g)) {
    const id = parseTagAttributes(tagMatch[1]).get('id');
    if (id) ids.add(id);
  }
  idCache.set(filePath, ids);
  return ids;
}

function extractLocalModuleImports(code) {
  const specs = new Set();
  for (const m of code.matchAll(/\b(?:import|export)\b[^'"]*?\bfrom\s*["']([^"']+)["']/g)) {
    specs.add(m[1]);
  }
  for (const m of code.matchAll(/\bimport\s*["']([^"']+)["']/g)) {
    specs.add(m[1]);
  }
  for (const m of code.matchAll(/\bimport\s*\(\s*["']([^"']+)["']\s*\)/g)) {
    specs.add(m[1]);
  }
  return [...specs];
}

function scriptReferencesWasm(scriptUrlPath, visiting = new Set()) {
  if (scriptWasmCache.has(scriptUrlPath)) return scriptWasmCache.get(scriptUrlPath);
  if (visiting.has(scriptUrlPath)) return false;
  visiting.add(scriptUrlPath);

  const full = resolveDistTarget(scriptUrlPath);
  if (!full) {
    scriptWasmCache.set(scriptUrlPath, false);
    return false;
  }
  const code = fs.readFileSync(full, 'utf8');
  if (WASM_LOADER_RE.test(code)) {
    scriptWasmCache.set(scriptUrlPath, true);
    return true;
  }

  const baseUrl = new URL(scriptUrlPath, SITE_ORIGIN);
  for (const spec of extractLocalModuleImports(code)) {
    if (!spec.startsWith('./') && !spec.startsWith('../') && !spec.startsWith('/')) continue;
    const resolved = new URL(spec, baseUrl);
    if (resolved.origin !== SITE_ORIGIN) continue;
    if (WASM_LOADER_RE.test(resolved.pathname) || scriptReferencesWasm(resolved.pathname, visiting)) {
      scriptWasmCache.set(scriptUrlPath, true);
      return true;
    }
  }

  scriptWasmCache.set(scriptUrlPath, false);
  return false;
}

// 1. Verify ALL internal, relative, and same-origin absolute links and fragment IDs.
for (const file of htmlFiles) {
  const relSource = path.relative(distDir, file);
  const baseUrl = new URL(pageUrlPath(file), SITE_ORIGIN);
  const html = fs.readFileSync(file, 'utf8');

  for (const match of html.matchAll(/<a\b([^>]*?)>/gi)) {
    const rawHref = (parseTagAttributes(match[1]).get('href') ?? '').trim();
    if (
      !rawHref ||
      rawHref.startsWith('mailto:') ||
      rawHref.startsWith('tel:') ||
      rawHref.startsWith('javascript:') ||
      rawHref.startsWith('data:')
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

// 2. Verify all 32 unique plugins and all 32 unique gallery demos exist in the built site.
const pluginsData = JSON.parse(fs.readFileSync(path.join(dataDir, 'plugins.json'), 'utf8'));
const uniquePluginIds = new Set(pluginsData.plugins.map((p) => p.id));
if (pluginsData.plugins.length !== EXPECTED_PLUGINS || uniquePluginIds.size !== EXPECTED_PLUGINS) {
  errors.push(
    `Expected ${EXPECTED_PLUGINS} unique plugins in plugins.json, found ${pluginsData.plugins.length} (${uniquePluginIds.size} unique)`,
  );
}
for (const plugin of pluginsData.plugins) {
  const page = path.join(distDir, 'plugins', plugin.id, 'index.html');
  if (!fs.existsSync(page)) {
    errors.push(`Missing plugin detail page: /plugins/${plugin.id}/`);
  }
}

const demosData = JSON.parse(fs.readFileSync(path.join(dataDir, 'demos.json'), 'utf8'));
const uniqueDemoIds = new Set(demosData.demos.map((d) => d.id));
if (demosData.demos.length !== EXPECTED_GALLERY_TILES || uniqueDemoIds.size !== EXPECTED_GALLERY_TILES) {
  errors.push(
    `Expected ${EXPECTED_GALLERY_TILES} unique demos in demos.json, found ${demosData.demos.length} (${uniqueDemoIds.size} unique)`,
  );
}
const galleryHtmlPath = path.join(distDir, 'gallery/index.html');
const galleryIds = getIdsInHtml(galleryHtmlPath);
for (const demo of demosData.demos) {
  if (!galleryIds.has(demo.id)) {
    errors.push(`Gallery page missing demo tile id="${demo.id}" from demos.json`);
  }
}

// 3. Verify /playground/ exists and renders all 32 preset options inside <select id="pg-preset">.
const playgroundHtmlPath = path.join(distDir, 'playground/index.html');
if (!fs.existsSync(playgroundHtmlPath)) {
  errors.push('Missing /playground/index.html');
} else {
  const playgroundHtml = fs.readFileSync(playgroundHtmlPath, 'utf8');
  const presetSelectMatch = playgroundHtml.match(/<select\b[^>]*\bid=["']pg-preset["'][^>]*>([\s\S]*?)<\/select>/i);
  if (!presetSelectMatch) {
    errors.push('Playground page missing <select id="pg-preset">');
  } else {
    const presetValues = new Set();
    for (const optMatch of presetSelectMatch[1].matchAll(/<option\b([^>]*)>/gi)) {
      const val = parseTagAttributes(optMatch[1]).get('value');
      if (val) presetValues.add(val);
    }
    for (const demo of demosData.demos) {
      if (!presetValues.has(demo.id)) {
        errors.push(`Playground <select id="pg-preset"> missing demo option value="${demo.id}"`);
      }
    }
  }
}

// 4. Verify every prose-only page loads zero Wasm scripts, including inline script bodies,
// side-effect imports, and relative/same-origin <script src>.
// Only the landing page, gallery, playground, two interactive guides, and the 30 plugin
// detail pages with gallery demos may reference the Wasm embed runtime.
const wasmAllowedPages = new Set([
  'index.html',
  'gallery/index.html',
  'playground/index.html',
  'guides/auto-sizing/index.html',
  'guides/easing-and-springs/index.html',
  ...pluginsData.plugins
    .filter((p) => p.hasGalleryDemo)
    .map((p) => `plugins/${p.id}/index.html`),
]);
let proseChecked = 0;
for (const file of htmlFiles) {
  const rel = path.relative(distDir, file).replaceAll(path.sep, '/');
  if (wasmAllowedPages.has(rel)) continue;
  proseChecked++;
  const baseUrl = new URL(pageUrlPath(file), SITE_ORIGIN);
  const html = fs.readFileSync(file, 'utf8');

  for (const scriptMatch of html.matchAll(/<script\b([^>]*)>([\s\S]*?)<\/script>/gi)) {
    const attrs = parseTagAttributes(scriptMatch[1] || '');
    const body = scriptMatch[2] || '';
    const src = attrs.get('src');
    if (src) {
      let resolvedSrc;
      try {
        resolvedSrc = new URL(src, baseUrl);
      } catch {
        resolvedSrc = null;
      }
      if (resolvedSrc && resolvedSrc.origin === SITE_ORIGIN) {
        if (WASM_LOADER_RE.test(resolvedSrc.pathname)) {
          errors.push(`Prose page ${rel} directly loads a Wasm script (${src})`);
        } else if (scriptReferencesWasm(resolvedSrc.pathname)) {
          errors.push(`Prose page ${rel} transitively loads Wasm via ${src}`);
        }
      }
    }
    if (body) {
      if (WASM_LOADER_RE.test(body)) {
        errors.push(`Prose page ${rel} contains inline Wasm loader reference`);
      }
      for (const spec of extractLocalModuleImports(body)) {
        if (!spec.startsWith('./') && !spec.startsWith('../') && !spec.startsWith('/')) continue;
        const resolved = new URL(spec, baseUrl);
        if (resolved.origin !== SITE_ORIGIN) continue;
        if (WASM_LOADER_RE.test(resolved.pathname) || scriptReferencesWasm(resolved.pathname)) {
          errors.push(`Prose page ${rel} inline-imports Wasm module via ${spec}`);
        }
      }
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
