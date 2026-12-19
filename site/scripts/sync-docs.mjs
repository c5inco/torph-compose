import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const siteDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const repoDir = path.resolve(siteDir, '..');
const docsOutDir = path.join(siteDir, 'src/content/docs');
const dataDir = path.join(siteDir, 'src/data');
const publicDir = path.join(siteDir, 'public');

function readVersion() {
  const raw = fs.readFileSync(path.join(repoDir, 'gradle.properties'), 'utf8');
  const match = raw.match(/^VERSION_NAME=(.+)$/m);
  if (!match) throw new Error('VERSION_NAME not found in gradle.properties');
  return match[1].trim();
}

const VERSION = readVersion();
const REPO_URL = 'https://github.com/c5inco/torph-compose';

const LINK_MAP = new Map([
  ['README.md', '/'],
  ['README.md#install', '/getting-started/install/'],
  ['CHANGELOG.md', '/changelog/'],
  ['BREAKING_CHANGES.md', '/migration/'],
  ['docs/PLUGINS.md', '/guides/custom-plugins/'],
  ['PLUGINS.md', '/guides/custom-plugins/'],
  ['docs/COMING_FROM_TORPH.md', '/guides/coming-from-torph/'],
  ['COMING_FROM_TORPH.md', '/guides/coming-from-torph/'],
  ['docs/RENDERING.md', '/internals/rendering/'],
  ['RENDERING.md', '/internals/rendering/'],
  ['docs/BENCHMARKS.md', '/internals/benchmarks/'],
  ['BENCHMARKS.md', '/internals/benchmarks/'],
  ['docs/REGRESSION_TESTING.md', '/internals/regression-testing/'],
  ['REGRESSION_TESTING.md', '/internals/regression-testing/'],
  ['docs/TYPOGRAPHY_REFERENCE.md', '/internals/typography-reference/'],
  ['TYPOGRAPHY_REFERENCE.md', '/internals/typography-reference/'],
  ['docs/STATUS.md', '/internals/status/'],
  ['STATUS.md', '/internals/status/'],
  ['reference/catalogue.md', '/plugins/'],
  ['reference/custom-plugins.md', '/guides/custom-plugins/'],
  ['LICENSE', `${REPO_URL}/blob/main/LICENSE`],
  ['NOTICE', `${REPO_URL}/blob/main/NOTICE`],
]);

function rewriteMarkdownLinks(markdown) {
  return markdown.replace(/\[([^\]]+)\]\(([^)\s]+)\)/g, (full, label, href) => {
    if (href.startsWith('http://') || href.startsWith('https://') || href.startsWith('#') || href.startsWith('/')) {
      return full;
    }
    if (LINK_MAP.has(href)) {
      return `[${label}](${LINK_MAP.get(href)})`;
    }
    const [filePart, hashPart] = href.split('#');
    if (LINK_MAP.has(filePart)) {
      const target = LINK_MAP.get(filePart);
      return `[${label}](${hashPart ? `${target}#${hashPart}` : target})`;
    }
    return full;
  });
}

function stripFrontmatter(markdown) {
  const normalized = markdown.replace(/\r\n/g, '\n');
  if (!normalized.startsWith('---\n')) return normalized;
  const end = normalized.indexOf('\n---\n', 4);
  if (end === -1) return normalized;
  return normalized.slice(end + 5);
}

function stripLeadingH1(markdown) {
  return markdown.replace(/^\s*#\s+.+\r?\n+/, '');
}

function yamlEscape(value) {
  return JSON.stringify(String(value));
}

function writeDocFile(relOutPath, { title, description, body, editPath }) {
  const outPath = path.join(docsOutDir, relOutPath);
  fs.mkdirSync(path.dirname(outPath), { recursive: true });
  const isMdx = relOutPath.endsWith('.mdx');
  const marker = isMdx
    ? '{/* Generated from repository source by site/scripts/sync-docs.mjs. Do not edit directly. */}'
    : '<!-- Generated from repository source by site/scripts/sync-docs.mjs. Do not edit directly. -->';
  const frontmatter = [
    '---',
    `title: ${yamlEscape(title)}`,
    `description: ${yamlEscape(description)}`,
    ...(editPath ? [`editUrl: ${yamlEscape(`${REPO_URL}/edit/main/${editPath}`)}`] : []),
    '---',
    '',
    marker,
    '',
  ].join('\n');
  const content = `${frontmatter}${body.trim()}\n`;
  if (fs.existsSync(outPath) && fs.readFileSync(outPath, 'utf8') === content) return;
  fs.writeFileSync(outPath, content);
}

// 1. Ingest canonical repo Markdown docs directly (single source of truth).
const INGESTED_DOCS = [
  {
    src: 'docs/PLUGINS.md',
    out: 'guides/custom-plugins.md',
    title: 'Custom Plugins',
    description: 'Author custom morph plugins with the morphPlugin DSL, receivers, hook priority, wheels, and error handling.',
  },
  {
    src: 'docs/COMING_FROM_TORPH.md',
    out: 'guides/coming-from-torph.md',
    title: 'Coming from Web Torph',
    description: 'API comparison with upstream lochie/torph and effect-by-effect differences in Jetpack Compose.',
  },
  {
    src: 'docs/RENDERING.md',
    out: 'internals/rendering.md',
    title: 'Rendering Internals',
    description: 'Single word-first pipeline, shared bounded layout cache, bidi geometry, deferred preparation, and tuning notes.',
  },
  {
    src: 'docs/BENCHMARKS.md',
    out: 'internals/benchmarks.md',
    title: 'Benchmarks & Performance',
    description: 'Draw allocation guard, Macrobenchmarks, Baseline Profile, and physical device profiling.',
  },
  {
    src: 'docs/REGRESSION_TESTING.md',
    out: 'internals/regression-testing.md',
    title: 'Regression Testing',
    description: 'Unit, Desktop, ABI, and Android differential parity test suites (MorphParityHarness).',
  },
  {
    src: 'docs/TYPOGRAPHY_REFERENCE.md',
    out: 'internals/typography-reference.md',
    title: 'Typography Reference',
    description: 'Independent BasicText pixel oracle verifying resting typography parity.',
  },
  {
    src: 'docs/STATUS.md',
    out: 'internals/status.md',
    title: 'Implementation Status',
    description: `Current ${VERSION} implementation status, pending items, and out-of-scope boundaries.`,
  },
  {
    src: 'CHANGELOG.md',
    out: 'changelog.md',
    title: 'Changelog',
    description: 'Release history for Torph for Jetpack Compose.',
  },
  {
    src: 'BREAKING_CHANGES.md',
    out: 'migration.md',
    title: 'Migration & Breaking Changes',
    description: 'Breaking changes and upgrade checklists across Torph releases.',
  },
];

for (const doc of INGESTED_DOCS) {
  const raw = fs.readFileSync(path.join(repoDir, doc.src), 'utf8');
  const body = rewriteMarkdownLinks(stripLeadingH1(stripFrontmatter(raw)));
  writeDocFile(doc.out, {
    title: doc.title,
    description: doc.description,
    body,
    editPath: doc.src,
  });
}

// Ingest Agent Skill page.
const skillRaw = fs.readFileSync(
  path.join(repoDir, '.agents/skills/using-torph-compose/SKILL.md'),
  'utf8',
);
const skillBody = rewriteMarkdownLinks(
  stripLeadingH1(stripFrontmatter(skillRaw))
    .replaceAll('`reference/catalogue.md`', '[Plugin Catalogue](/plugins/)')
    .replaceAll('`reference/custom-plugins.md`', '[Custom Plugins](/guides/custom-plugins/)'),
);
const skillInstallHeader = [
  `Install this skill into Amp or any agent supporting \`.agents/skills/\` for up-to-date \`${VERSION}\` API rules and plugin usage:`,
  '',
  '```bash',
  'amp skill add c5inco/torph-compose/.agents/skills/using-torph-compose',
  '```',
  '',
  'Machine-readable site indexes are also published at [`/llms.txt`](/llms.txt) and [`/llms-full.txt`](/llms-full.txt).',
  '',
].join('\n');

writeDocFile('ai-skill.md', {
  title: 'AI Agent Skill',
  description: `Install and use the official ${VERSION} agent skill for Torph for Jetpack Compose.`,
  body: `${skillInstallHeader}\n${skillBody}`,
  editPath: '.agents/skills/using-torph-compose/SKILL.md',
});

// 2. Parse plugin catalogue + demos.json to generate structured plugins.json and 32 plugin pages.
const demosManifest = JSON.parse(fs.readFileSync(path.join(dataDir, 'demos.json'), 'utf8'));
const demosById = new Map(demosManifest.demos.map((d) => [d.id, d]));

const catalogueRaw = fs.readFileSync(
  path.join(repoDir, '.agents/skills/using-torph-compose/reference/catalogue.md'),
  'utf8',
);

function parseCatalogue(markdown) {
  const plugins = [];
  let moduleName = ':torph-compose';
  let category = 'Built-in';
  let inEnums = false;
  const caveatsLines = [];

  for (const line of markdown.split(/\r?\n/)) {
    if (line.startsWith('## Built-in plugins')) {
      moduleName = ':torph-compose';
      category = 'Built-in';
      inEnums = false;
      continue;
    }
    if (line.startsWith('## Catalogue plugins')) {
      moduleName = ':torph-plugins';
      inEnums = false;
      continue;
    }
    if (line.startsWith('## Enums and platform caveats')) {
      inEnums = true;
      continue;
    }
    if (inEnums) {
      caveatsLines.push(line);
      continue;
    }
    if (line.startsWith('### ')) {
      category = line.slice(4).trim();
      continue;
    }
    const match = line.match(/^- `([a-z]+)\((.*)\)`: (.+)$/);
    if (!match) continue;
    const [, id, params, summary] = match;
    const demo = demosById.get(id) ?? null;
    plugins.push({
      id,
      name: `${id}()`,
      signature: `${id}(${params})`,
      params,
      module: moduleName,
      category,
      summary: summary.trim(),
      requiresApi31: summary.includes('@RequiresApi(31)'),
      hasGalleryDemo: Boolean(demo),
      demo,
    });
  }
  return { plugins, caveatsMarkdown: caveatsLines.join('\n').trim() };
}

const { plugins, caveatsMarkdown } = parseCatalogue(catalogueRaw);
const builtInCount = plugins.filter((p) => p.module === ':torph-compose').length;
const catalogueCount = plugins.filter((p) => p.module === ':torph-plugins').length;

if (builtInCount !== 6 || catalogueCount !== 26 || plugins.length !== 32) {
  throw new Error(
    `Expected 6 built-in + 26 catalogue plugins (32 total), parsed ${builtInCount} + ${catalogueCount} = ${plugins.length} from catalogue.md`,
  );
}

fs.mkdirSync(dataDir, { recursive: true });
fs.writeFileSync(
  path.join(dataDir, 'plugins.json'),
  `${JSON.stringify({ version: VERSION, plugins, caveatsMarkdown }, null, 2)}\n`,
);

// Remove only stale generated plugin .md/.mdx pages (preserving handwritten files like index.mdx).
const GENERATED_MARKER = 'Generated from repository source by site/scripts/sync-docs.mjs.';
const pluginsDocsDir = path.join(docsOutDir, 'plugins');
fs.mkdirSync(pluginsDocsDir, { recursive: true });
const expectedPluginFiles = new Set(plugins.map((p) => `${p.id}.${p.demo ? 'mdx' : 'md'}`));
for (const entry of fs.readdirSync(pluginsDocsDir)) {
  if ((!entry.endsWith('.md') && !entry.endsWith('.mdx')) || expectedPluginFiles.has(entry)) continue;
  const candidate = path.join(pluginsDocsDir, entry);
  if (fs.readFileSync(candidate, 'utf8').includes(GENERATED_MARKER)) {
    fs.rmSync(candidate, { force: true });
  }
}

function defaultSnippetFor(plugin) {
  if (plugin.demo?.code) return plugin.demo.code;
  if (plugin.id === 'fade') {
    return 'TextMorph(text = title, plugins = listOf(groups(), fade()))';
  }
  if (plugin.id === 'scale') {
    return 'TextMorph(text = title, plugins = listOf(standard(), scale(from = 0.95f)))';
  }
  return `TextMorph(text = title, plugins = listOf(${plugin.id}()))`;
}

for (const plugin of plugins) {
  const depLine =
    plugin.module === ':torph-compose'
      ? `implementation("des.c5inco.torph:torph-compose:${VERSION}")`
      : `implementation("des.c5inco.torph:torph-plugins:${VERSION}")`;
  const hasDemo = Boolean(plugin.demo);
  const lines = [
    ...(hasDemo ? ["import MorphDemo from '../../../components/MorphDemo.astro';", ''] : []),
    `\`${plugin.signature}\``,
    '',
    `- **Module:** \`${plugin.module}\` (\`des.c5inco.torph.plugins.${plugin.id}\`)`,
    `- **Category:** ${plugin.category}`,
    ...(plugin.requiresApi31
      ? [
          '- **Android API 31+:** Annotated `@RequiresApi(31)`. Hardware canvases on API 31+ render blur via `RenderEffect`; older Android versions and software canvases run the motion without blur.',
        ]
      : []),
    '',
    plugin.summary,
    ...(hasDemo ? ['', `<MorphDemo id=${JSON.stringify(plugin.id)} />`] : []),
    '',
    '## Usage',
    '',
    '```kotlin',
    'import des.c5inco.torph.compose.TextMorph',
    'import des.c5inco.torph.plugins.*',
    ...(plugin.demo?.code.includes('.milliseconds')
      ? ['import kotlin.time.Duration.Companion.milliseconds']
      : []),
    '',
    defaultSnippetFor(plugin),
    '```',
    '',
    '## Dependency',
    '',
    '```kotlin',
    depLine,
    '```',
  ];

  if (plugin.demo) {
    lines.push(
      '',
      '## Interactive gallery sample',
      '',
      `${plugin.demo.blurb}`,
      '',
      `- **Gallery \`TextMorph\` duration argument:** \`${plugin.demo.durationMs} ms\``,
      '',
      'Sample values cycled in the gallery:',
      '',
      ...plugin.demo.values.map((v) => `- \`${v.replace(/\n/g, ' ↵ ')}\``),
      '',
      `[Open \`${plugin.name}\` in the Gallery →](/gallery/#${plugin.id}) · [Customize in Playground →](/playground/?demo=${plugin.id})`,
    );
  } else {
    const playgroundQuery = plugin.id === 'scale' ? 'plugins=standard,scale' : `plugins=${plugin.id}`;
    lines.push(
      '',
      '## Stacking note',
      '',
      plugin.id === 'fade'
        ? '`fade()` is included in the default plugin list (`listOf(numbers(), groups(), fade())`) and combined with `groups()` and `words()` across the [Interactive Gallery](/gallery/).'
        : '`scale()` is a decorator plugin designed to stack alongside `standard()` or other motion plugins such as `odometer()` and `fade()`.',
      '',
      `[Try \`${plugin.name}\` in the Playground →](/playground/?${playgroundQuery})`,
    );
  }

  lines.push('', '[← Back to all 32 plugins](/plugins/)');

  writeDocFile(`plugins/${plugin.id}.${hasDemo ? 'mdx' : 'md'}`, {
    title: plugin.name,
    description: `${plugin.name} (${plugin.module}, ${plugin.category}): ${plugin.summary}`,
    body: lines.join('\n'),
  });
}

// 3. Emit /llms.txt and /llms-full.txt for AI tooling.
const llmsTxt = [
  `# Torph for Jetpack Compose (${VERSION})`,
  '',
  '> Morphing text animations for Jetpack Compose (Android minSdk 24+) and Compose for Desktop (JVM 17+).',
  '',
  '## Getting Started',
  '- [Install](https://torph-compose.c5inco.dev/getting-started/install/): GitHub Pages Maven, mavenLocal(), composite builds, requirements',
  '- [Quick Start](https://torph-compose.c5inco.dev/getting-started/quick-start/): Basic TextMorph, plugin stacking, smooth auto-sizing',
  '',
  '## Guides',
  '- [Smooth Auto-Sizing](https://torph-compose.c5inco.dev/guides/auto-sizing/): MorphAutoSize.StepBased, Presets, and Styles ladders',
  '- [Easing, Springs & Clipping](https://torph-compose.c5inco.dev/guides/easing-and-springs/): MorphEase.Curve, live MorphEase.Spring, MorphClip',
  '- [Custom Plugins](https://torph-compose.c5inco.dev/guides/custom-plugins/): morphPlugin DSL, receivers, hook priority, wheels, slots',
  '- [Accessibility & Custom Containers](https://torph-compose.c5inco.dev/guides/accessibility-and-containers/): Semantics, reduced motion, Modifier.textMorph, ColorProducer',
  '- [Coming from Web Torph](https://torph-compose.c5inco.dev/guides/coming-from-torph/): API mapping and effect differences from lochie/torph',
  '',
  '## Reference & Interactive',
  '- [API Reference](https://torph-compose.c5inco.dev/reference/api/): TextMorph, Modifier.textMorph, MorphOptions, MorphAutoSize, :torph-core',
  '- [Plugin Catalogue (32 plugins)](https://torph-compose.c5inco.dev/plugins/): All 6 built-in and 26 catalogue plugins',
  '- [Interactive Gallery](https://torph-compose.c5inco.dev/gallery/): Live Compose Wasm gallery with 32 interactive tiles',
  '- [Interactive Playground](https://torph-compose.c5inco.dev/playground/): Compose custom text, plugin stacks, timing curves, springs, and MorphAutoSize live with generated Kotlin code',
  '',
  '## Internals & Releases',
  '- [Rendering Internals](https://torph-compose.c5inco.dev/internals/rendering/)',
  '- [Benchmarks & Performance](https://torph-compose.c5inco.dev/internals/benchmarks/)',
  '- [Regression Testing](https://torph-compose.c5inco.dev/internals/regression-testing/)',
  '- [Typography Reference](https://torph-compose.c5inco.dev/internals/typography-reference/)',
  '- [Implementation Status](https://torph-compose.c5inco.dev/internals/status/)',
  '- [Changelog](https://torph-compose.c5inco.dev/changelog/)',
  '- [Migration & Breaking Changes](https://torph-compose.c5inco.dev/migration/)',
  '- [AI Agent Skill](https://torph-compose.c5inco.dev/ai-skill/)',
  '',
  '## Full Documentation',
  '- [llms-full.txt](https://torph-compose.c5inco.dev/llms-full.txt): Consolidated API, skill, plugin catalogue, and custom plugin reference',
  '',
].join('\n');

const customPluginsRef = fs.readFileSync(
  path.join(repoDir, '.agents/skills/using-torph-compose/reference/custom-plugins.md'),
  'utf8',
);
const llmsFullTxt = [
  `# Torph for Jetpack Compose (${VERSION}) — Full Reference`,
  '',
  stripFrontmatter(skillRaw).trim(),
  '',
  '---',
  '',
  catalogueRaw.trim(),
  '',
  '---',
  '',
  customPluginsRef.trim(),
  '',
].join('\n');

fs.mkdirSync(publicDir, { recursive: true });
fs.writeFileSync(path.join(publicDir, 'llms.txt'), llmsTxt);
fs.writeFileSync(path.join(publicDir, 'llms-full.txt'), llmsFullTxt);

console.log(
  `[sync-docs] Synced ${INGESTED_DOCS.length + 1} repo docs, ${plugins.length} plugin pages, plugins.json, and llms.txt (${VERSION})`,
);
