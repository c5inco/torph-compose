import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import demosManifest from '../data/demos.json';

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
  title: string;
  isSizingDemo: boolean;
  blurb: string;
  values: string[];
  fallback: string;
  fit: string | null;
  durationMs: number;
  variant: TileFontVariant;
  plugins: string[];
  locale: string | null;
  code: string;
}

export const GALLERY_TILES: GalleryTile[] = demosManifest.demos as GalleryTile[];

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
  return tile.title;
}

export function getDemo(id: string): GalleryTile & { label: string } {
  const tile = TILES_BY_ID.get(id);
  if (!tile) {
    throw new Error(`Unknown Torph demo id "${id}". Expected one of: ${GALLERY_TILES.map((t) => t.id).join(', ')}`);
  }
  return { ...tile, label: tile.title };
}
