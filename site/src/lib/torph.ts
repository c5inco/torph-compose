import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

function findGradleProperties(): string {
  const roots = [process.cwd(), path.dirname(fileURLToPath(import.meta.url))];
  for (const start of roots) {
    let dir = path.resolve(start);
    while (true) {
      const candidate = path.join(dir, 'gradle.properties');
      if (fs.existsSync(candidate)) return candidate;
      const parent = path.dirname(dir);
      if (parent === dir) break;
      dir = parent;
    }
  }
  throw new Error('Could not locate gradle.properties in any parent directory.');
}

function readGradleProperties(): Record<string, string> {
  const propsPath = findGradleProperties();
  const props: Record<string, string> = {};
  const lines = fs.readFileSync(propsPath, 'utf8').split(/\r?\n/);
  for (const line of lines) {
    const trimmed = line.trim();
    if (!trimmed || trimmed.startsWith('#')) continue;
    const eq = trimmed.indexOf('=');
    if (eq === -1) continue;
    props[trimmed.slice(0, eq).trim()] = trimmed.slice(eq + 1).trim();
  }
  return props;
}

const gradleProps = readGradleProperties();

export const TORPH_VERSION = gradleProps.VERSION_NAME ?? '0.5.0';
export const TORPH_GROUP = gradleProps.GROUP ?? 'des.c5inco.torph';
export const TORPH_MAVEN_URL = 'https://c5inco.github.io/torph-compose/maven';
export const TORPH_REPO_URL = 'https://github.com/c5inco/torph-compose';
export const TORPH_SVG_PATH = 'M2 4H22M2 8H22M8 8V21M12 8V21M16 8V21';

export type TileFontVariant = 'sans' | 'mono' | 'digits';

export interface GalleryTile {
  id: string;
  title?: string;
  fallback: string;
  fit?: string;
  variant?: TileFontVariant;
  blurb?: string;
  snippet?: string;
}

/**
 * Mirrors web-demo/src/wasmJsMain/resources/index.html and Gallery.kt featured order.
 * Phase 2 will generate this directly from PluginDemo.kt / PreviewStyle.kt via demos.json.
 */
export const GALLERY_TILES: GalleryTile[] = [
  { id: 'wave', fallback: 'Howdy', fit: 'Hi there', blurb: 'Letter by letter, text drops in with an underdamped spring bounce.' },
  { id: 'odometer', fallback: '$1,300', variant: 'digits', blurb: 'Each digit place turns smoothly through intermediate values.' },
  { id: 'auto-size', title: 'Auto-size', fallback: '$1,250,000', blurb: 'Matching digits shrink and grow to fit the available width.' },
  { id: 'flap', fallback: 'BOARDING', fit: 'DEPARTING', variant: 'mono', blurb: 'Flips through letters like a departures board.' },
  { id: 'inflate', fallback: 'Pop!', fit: 'Party time' },
  { id: 'slot', fallback: 'Status: Away', fit: 'Status: Online' },
  { id: 'type-scale', title: 'Type scale', fallback: 'Monthly revenue\n$1,248,920', blurb: 'Steps across paired font sizes, line heights, and weights to fit a bounded card.' },
  { id: 'scramble', fallback: 'Connected', fit: 'Signal lost', variant: 'mono' },
  { id: 'numbers', fallback: '$1,300', variant: 'digits' },
  { id: 'standard', fallback: '99 views', fit: '100 views' },
  { id: 'groups', fallback: 'FEEDBACK' },
  { id: 'words', fallback: 'Ship it Tuesday', fit: 'Ship it Thursday' },
  { id: 'caseless', fallback: 'Hello World', fit: 'HELLO WORLD' },
  { id: 'mask', fallback: 'The wallet for\neveryday savings', fit: 'your whole family' },
  { id: 'typewriter', fallback: 'Hello world', fit: 'Goodbye world' },
  { id: 'squash', fallback: 'Blue Red Green' },
  { id: 'countup', fallback: '$1,284', fit: '$12,950', variant: 'digits' },
  { id: 'trend', fallback: '$1,289.15', variant: 'digits' },
  { id: 'reveal', fallback: '4929 1038 5521 4242', variant: 'digits' },
  { id: 'lookalike', fallback: 'H4CK3R', variant: 'mono' },
  { id: 'dissolve', fallback: 'Reconnecting' },
  { id: 'shatter', fallback: 'Broken', fit: 'Repaired' },
  { id: 'glitch', fallback: 'SIGNAL LOST', fit: 'SYSTEM ONLINE' },
  { id: 'neon', fallback: 'CLOSED', fit: 'OPEN LATE' },
  { id: 'tokens', fallback: 'src/lib/plugin.ts', fit: 'src/plugins/blur.ts', variant: 'mono' },
  {
    id: 'rows',
    fallback: 'Katherine  2,290\nAda        2,140\nGrace      2,010\nMargaret   1,505',
    variant: 'mono',
  },
  {
    id: 'redline',
    fallback: 'function greet(name, greeting) {\n  const text = greeting + " " + name;\n  return text;\n}',
    fit: 'function greet(name, greeting = "Hi") {',
    variant: 'mono',
  },
  { id: 'roll', fallback: 'Tuesday', fit: 'Wednesday' },
  { id: 'ripple', fallback: 'hello there', fit: 'well hello there' },
  { id: 'stamp', fallback: 'Draft Reviewed', fit: 'Draft Reviewed Approved' },
  { id: 'blur', fallback: 'Transaction Safe', fit: 'Processing Transaction' },
  { id: 'smoke', fallback: 'Campfire', fit: 'Extinguished' },
];

export const TILES_BY_ID = new Map(GALLERY_TILES.map((tile) => [tile.id, tile]));

export interface HeroPreset {
  id: string;
  label: string;
  code: string;
}

export const HERO_PRESETS: HeroPreset[] = [
  {
    id: 'wave',
    label: 'wave()',
    code: 'TextMorph(text, plugins = listOf(wave()))',
  },
  {
    id: 'odometer',
    label: 'odometer()',
    code: 'TextMorph(value = price, decimals = 2, plugins = listOf(odometer()))',
  },
  {
    id: 'auto-size',
    label: 'Auto-size',
    code: 'TextMorph(text, maxLines = 1, autoSize = MorphAutoSize.StepBased(10.sp, 72.sp, 1.sp))',
  },
  {
    id: 'flap',
    label: 'flap()',
    code: 'TextMorph(text, duration = 900.milliseconds, plugins = listOf(flap()))',
  },
];

export const FEATURED_DEMO_IDS = ['odometer', 'auto-size', 'type-scale'] as const;

export function tileDisplayTitle(tile: GalleryTile): string {
  return tile.title ?? `${tile.id}()`;
}
