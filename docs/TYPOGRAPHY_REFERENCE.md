# Independent typography reference

`TypographyReferenceTest` compares settled `TextMorph` output directly against Compose's `BasicText` composable. Unlike [the differential harness](REGRESSION_TESTING.md), `BasicText` uses Compose's whole-paragraph renderer without touching morph segments, character unions, or the shared measurer.

## Contracts

Both subjects receive identical text, explicit `TextStyle` and color, `FontFamily.Resolver`, `Density` (numeric density and font scale), `LayoutDirection`, and width constraints, with distinct underlying paragraph instances. `BasicText.onTextLayout` supplies the reference metrics.

Every corpus case asserts:

- **Exact layout metadata:** occupied size, paragraph size, line starts and ends, line edges, line top/bottom, per-line baselines, and first/last baseline.
- **Exact pixels (for `Exact` cases):** both a software raster comparison of the paragraphs and a hardware node capture comparison, with zero tolerance or fuzzy masks. Both panes render at physical origin `(256, 256)` inside a `1024 × 640` canvas and verify no ink touches the outer edges so cropping cannot hide misplaced glyphs.
- **Negative control (`independentReferenceDetectsDeliberatelyDisplacedGlyph`):** shifts one glyph by 2 px and verifies both software and hardware comparisons report differing pixels.

Both subjects set `PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)` so the oracle tests deterministic platform shaping rather than asynchronous EmojiCompat initialization (async font and EmojiCompat loading are tested separately in `MorphFontAndMotionTest`).

## Corpus and policies

Each case in `typographyCases()` (51 cases total across `AUTO`, `WORD`, and `GRAPHEME`) carries one of two policies:

- **`Exact`:** fails on any differing software or hardware pixel.
- **`Characterize`:** still requires exact layout metadata, but records pixel differences as explicit, named known differences rather than failing the assertion.

The suite runs the 51-case corpus under two rendering paths:

1. **Eager segmented path (`settledRendererComparedWithIndependentBasicText`):** 43 `Exact` cases and 8 `Characterize` cases covering inter-segment kerning (`AVATAR To Wa` in all 3 modes), `GRAPHEME`-split ligatures (`office affinity ffi`) and Arabic (`مرحبا بالعالم`), an unwrapped long word in `WORD` mode (`Supercalifragilisticexpialidocious` at 100 px width), and wrapped line boundaries in `AUTO`/`WORD` mode. All bidi cases (including mixed script, brackets, and isolates) are `Exact`.
2. **Deferred initial path (`deferredInitialRendererMatchesEveryIndependentCorpusCase`):** 48 `Exact` cases and 3 `Characterize` cases (only the wrapped cases, which deliberately fall back to the eager renderer). Asserts that single-line cases keep `deferredLayout != null` with `preparedSegmentCount == 0`, and wrapped cases take the eager fallback.

New corpus cases should default to `Exact` unless they explicitly document a known shaping or wrapping limitation. Do not silence a new failure by adding a pixel tolerance.

## Artifacts

Every case writes its captures and metrics under `torph-compose/build/outputs/connected_android_test_additional_output/.../typography-reference/` (`corpus/`, `deferred-initial-corpus/`, and `oracle-self-check/`):

- `software-reference.png`, `software-morph.png`, `software-diff.png`
- `hardware-reference.png`, `hardware-morph.png`, `hardware-diff.png`
- `metadata.json` (differing pixel counts, text/style/environment, line and character metrics, bidi run directions, segment cells)
- `results.json` (summary across all cases)

Diff images mark every unequal pixel in magenta.

## Running

```bash
./gradlew :torph-compose:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=des.c5inco.torph.compose.TypographyReferenceTest
```

The test wakes the screen and dismisses a nonsecure keyguard before hardware capture (a device with a secure lock screen must be unlocked first). `keepScreenOn` is restored on disposal, and no persistent animation or refresh settings are modified.
