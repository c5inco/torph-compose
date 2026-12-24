# Rendering internals

How `:torph-compose` measures, caches, places, and draws morphing text in `0.5.1`.

## Single word-first pipeline

Every `TextMorph` call runs through one word-first renderer on a single Compose node:

1. **Sequence and preparation:** The first plugin returning a non-null `tween` owns multi-step sequences such as `countup()`. For each morph, every plugin runs `prepare` in list order before motion hooks evaluate.
2. **Segmentation and diffing:** `:torph-core` segments text using the active `Segmenter` (`IcuSegmenter` on Android via `android.icu`, ICU4J on Desktop) and the configured cutters (`NumbersCutter` by default). The first `whole` cut claims the full string; otherwise the first plugin to claim a word cuts it. Shared segments keep their IDs across edits; removed segments either exit immediately or linger according to the largest `lingerFraction`.
3. **Motion and ink hooks:** Plugins route segments via `classify`, claim contiguous replacements via run hooks, declare primary `enter`/`persist`/`exit` property tracks (`x`, `y`, `alpha`, `scale`, `rotation`, `moverX`, `moverY`, `blur`, etc.), and layer `decorate` hooks or custom painters in list order.
4. **Layout and draw:** Animation state lives in plain float channels driven by one frame loop and read only during layout and draw, so composition does not run per frame. Drawing happens inside its own graphics layer (`RedrawIsolationTest` verifies sibling redraws do not re-record text), and `ColorProducer` lambdas evaluate inside `MorphDrawNode` so color animations skip composition and layout. When `MorphAutoSize` is set, layout fits the target paragraph (`StepBased` and `Presets` binary-search `sp` steps; `Styles` linearly scans priority-ordered `TextStyle` candidates merged over the base style) and scales persistent segments smoothly around their baselines while they move. Setting `sizeMode = MorphSizeMode.Snap` skips the per-frame bounds layout pass (without disabling auto-size scaling).
5. **Paragraph-space brushes:** At rest, `TextStyle.brush` draws directly on the full paragraph. During a morph (including multi-line morphs), when all active segments share the same brush and alpha and no `style.shadow`, `style.background`, or custom segment painter is active, segments render into an isolated layer tinted via a cached `BlendMode.SrcIn` paragraph-space brush pass so gradients stay continuous across moving segments.

## Shared bounded layout cache

`rememberTextMorphState()` acquires a bounded `TextMeasurer` (`SHARED_LAYOUT_CAPACITY = 256`, backed by Compose's own LRU) from `TextMeasurerPool` (a 16-entry LRU of environments):

- **Environment isolation:** Entries key on weak owner (view/window), `FontFamily.Resolver`, `Density` (and font scale), `LayoutDirection`, and `LocaleList`. Weak references keep disposed views and states collectible; eviction only drops future sharing while live states retain their own measurer.
- **Thread confinement:** Sharing runs on the main UI thread only; background composition receives an isolated bounded measurer.
- **Stale fonts:** Per-state segment layout caches reject stale resolved fonts (including odometer digit strips). An unchanged-text async font or EmojiCompat completion waits for an active morph to settle, then invalidates layout without cancelling the in-flight generation.

## Bidi placement and geometry

Character bounding boxes at bidirectional boundaries can report inverted or ambiguous horizontal edges. `:torph-compose` handles bidi segments separately from plain LTR ASCII:

- **Selection geometry:** `BidiRangeBounds` computes single-line range bounds from platform embedding levels and Compose's primary/secondary caret positions, caching queried coordinates per layout. Wrapped lines, negative letter spacing, empty ranges, surrogate/ZWJ/variation-selector/keycap runs, and any disagreement between platform levels and Compose's resolved directions fall back to `TextLayoutResult.getPathForRange().getBounds()`.
- **Run direction:** Single-run bidi segments measure standalone layouts with their resolved run direction so mirrored glyphs (such as parentheses in RTL runs) match the full paragraph. Segments spanning opposite-direction runs (such as a mixed Latin/Hebrew word) keep the paragraph's resolved base direction so internal runs do not reorder.
- **Origin alignment:** Standalone bidi segment layouts align to the selection range by subtracting the standalone layout's `getLineLeft(0)` while keeping the full paragraph's baseline.

## Bounded deferred first-layout preparation

Creating standalone segment layouts and animation channels on first display adds unnecessary work when a label has not changed yet. Eligible initial layouts draw the measured full paragraph once and defer per-segment preparation until the first text change:

- **Eligibility:** Single line (`lineCount == 1`), not truncated, at most 64 UTF-16 code units, `text.length * segments.size <= 4096`, nonnegative letter spacing, positive horizontal scale (`scaleX > 0`), no `Shadow`, no `BaselineShift`, and `debug = false`. Ineligible, truncated, or wrapped inputs use the eager path immediately. Public `segments` and `liveCount` remain available on first layout either way.
- **Shaped paragraph regions:** On the first text change, both old and new sides slice regions directly from their shaped full paragraphs rather than reshaping each character or word independently. Plain LTR ASCII uses batched character boxes; other scripts use `BidiRangeBounds` / selection intervals clipped with hard rectangular intervals (giving visual edge regions ownership of outer glyph overhang). Only intermediate odometer rows still measure standalone digit layouts; the final row draws the native target region.
- **Handoff:** A short isolated premultiplied blend (at most 64 ms, never longer than the morph duration) transitions from the initial whole paragraph into moving regions without double-fading shared ink. It is skipped, or ended early on a retarget, when a slotted segment moves, or when a glyph the copy drew is discarded or a figure leaves with no exit hook, so the copy doesn't show those glyphs after they are gone. A discarded space keeps the handoff, so its `TextStyle.background` can still fade out with the copy. At rest after settling, eligible labels again draw the full paragraph once.
- **Diagnostics:** `TextMorphDiagnostics.forceEagerPreparation` forces the eager path for controlled tests and benchmarks.

## Platform ink and tuning notes

- **Blur:** On Android API 31+, `blur()`, `smoke()`, and the `blur` property use hardware `RenderEffect` in half-pixel steps up to 64 px. Software canvases and Android below API 31 keep the motion without blur. Desktop blurs via a Skia image filter on every canvas.
- **Clipping:** `MorphClip` controls the vertical clip band and soft fade edges for rolling (`odometer()`) and sliding (`numbers()`, `SlotInk.Figures`) digits. `SlotInk.Hard` (`slot()`) clips directly at the cell boundary without soft edges.
- **Long text and fixed slots:** Use `sizeMode = MorphSizeMode.Snap` for fixed-width counters to skip per-frame bounds layout, and `Segmentation.WORD` for long labels to cut segment count (the automatic word fallback above 300 segments is a heuristic, not a hard cap). Measure both first display and first update when profiling short labels, and profile wheels, custom painters, blur, and tweens (`countup()`) on target hardware.
