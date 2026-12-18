# Plugin catalogue reference (`des.c5inco.torph.plugins`)

All 32 plugins share the `des.c5inco.torph.plugins` package. Import `des.c5inco.torph.plugins.*`.

## Contents

- [Built-in plugins (`:torph-compose`)](#built-in-plugins-torph-compose)
- [Catalogue plugins (`:torph-plugins`)](#catalogue-plugins-torph-plugins)
- [Enums and platform caveats](#enums-and-platform-caveats)

## Built-in plugins (`:torph-compose`)

Ship with `:torph-compose` (no `:torph-plugins` dependency required). Omitting `plugins` on `TextMorph` runs `listOf(numbers(), groups(), fade())`.

- `standard()`: Bundles `numbers()`, `groups()`, and `fade()` into one plugin that owns plain text. Use as `extends = standard()` in custom plugins or alongside decorators like `scale()`.
- `numbers()`: Morphs figures by place value; digits drop in from above and symbols rise from below behind a soft mask. Does not fade plain text on its own.
- `odometer(trend: OdometerTrend = OdometerTrend.Auto)`: Rolls each changed digit through intermediate values (`OdometerTrend.Auto`, `Up`, `Down`) using `MorphKinds.WHEEL_UP` / `MorphKinds.WHEEL_DOWN`. Already fades plain text individually; pair with `groups()` for run scaling, or place before text effects (`listOf(odometer(), wave())`).
- `groups()`: Scales and fades wholly replaced runs of 6 or more boxes as one shape.
- `fade()`: Fades plain text in and out while shared characters glide with their neighbors.
- `scale(from: Float = 0.95f)`: Decorator that scales arriving text from `from` and shrinks exits to `from` alongside other motion.

## Catalogue plugins (`:torph-plugins`)

Require `implementation("des.c5inco.torph:torph-plugins:0.5.0")`.

### Numbers and data

- `countup(time: Duration = 1000.milliseconds, steps: Int = 24)`: Extends `standard()` and generates a multi-step string `tween` counting through intermediate formatted values with locale grouping, precision, and affixes. Expects one numeric amount; declines malformed grouping.
- `trend(up: Color = Color(0xff4ade80), down: Color = Color(0xffff6b6b))`: Extends `standard()` and decorates arriving ink green on an increase and red on a decrease. Expects one numeric amount.
- `reveal(stagger: Float = 0.08f)`: Claims all words by character position and turns each changed place over to swap its glyph edge-on (affects prose as well as figures).

### Matching and structure

- `words()`: Cutting/matching-only plugin that swaps changed words whole instead of matching shared letters inside them. Put ahead of a motion plugin (`listOf(words(), slot())`) to swap all words whole including numbers, or after (`listOf(slot(), words())`) to keep numeric place-value cutting while swapping prose words whole.
- `caseless()`: Keeps a letter's box on case-only changes and pops it to the new case in place.
- `tokens()`: Keeps shared segments of paths and joined identifiers together. Pair with `standard()`.
- `rows(key: (String) -> String = { it })`: Tracks multi-line items by `key` across reorderings. Keys must be unique per line (uses `associateBy`). Remember the plugin if `key` captures state.
- `redline(lingerFraction: Float = 1.5f, removed: Color = Color(0xffff6b6b), added: Color = Color(0xff6bdc8b))`: Strikes removed words and underlines additions before closing layout gaps.

### Masks and reveals

- `mask(from: MaskSide = MaskSide.Below, stagger: Float = 0.04f, cascade: MaskCascade = MaskCascade.Word, letters: Boolean = false, bounce: Boolean = false, clear: Float = 0.25f)`: Clears old words behind their line before new ones slide in. Also has a lambda overload `mask(from: (MorphPrepareContext) -> MaskSide, ...)` (remember the plugin if the lambda captures state). `MaskSide.Auto` drops from above when the first figure decreases.
- `slot(direction: SlotDirection = SlotDirection.Up)`: Rolls old text out one edge of a hard cell (`SlotInk.Hard`) as new text enters the other.
- `roll(direction: SlotDirection = SlotDirection.Up)`: Rotates the whole value around a horizontal axis behind its face.
- `typewriter(keystroke: Duration = 45.milliseconds)`: Backspaces old text from the end, then types in the new text with a caret.

### Playful and physical

- `wave(height: TextUnit = 0.6.em, stagger: Float = 0.12f)`: Drops letters in with an underdamped spring (`MorphEase.Spring(stiffness = 320f, damping = 14f)`) and lets exits fall away.
- `squash(stretch: Float = 0.5f, hop: TextUnit = 0.6.em)`: Hops letters to new positions with squash, stretch, and landing splat.
- `inflate(overshoot: Float = 0.2f, stagger: Float = 0.1f)`: Inflates letters past full size on arrival; exits swell and pop away.
- `ripple(spread: Float = 0.06f)`: Staggers arrivals outward from the first differing character.
- `stamp(lift: Float = 1.8f)`: Drops new text onto the line with impact recoil.

### Glyph cycling

- `flap(glyphs: String = " ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789:", flips: Int = 6)`: Flips through a departures-board drum of glyphs per position.
- `scramble(glyphs: String = "abcdefghijklmnopqrstuvwxyz0123456789", rate: Duration = 40.milliseconds, stagger: Float = 0.08f)`: Decodes new text from random characters in reading order (leaves multi-grapheme boxes intact).
- `lookalike(families: List<String>, rate: Duration = 45.milliseconds)`: Cycles through visually similar glyphs before settling. `families` defaults to the library's built-in Latin and digit lookalike families.

### Ink and atmospheric

- `blur(amount: TextUnit = 0.1.em, rise: TextUnit = 0.35.em, stagger: Float = 0.15f)`: `@RequiresApi(31)`. Rises into focus with a blur filter. Sets a plugin-level `MorphEase.Spring(stiffness = 265f, damping = 32.6f)`, so `TextMorph(duration = ...)` is ignored unless the caller also passes `ease`.
- `smoke(rise: Float = 1.4f)`: `@RequiresApi(31)`. Drifts upward and disperses with blur.
- `dissolve(grain: Float = 0.3f)`: Breaks ink into a halftone dot screen.
- `shatter(spread: Float = 0.5f)`: Assembles ink from polygonal shards and lets exits fall away.
- `glitch(colors: Pair<Color, Color> = Color(0xffff2a6d) to Color(0xff05d9e8), cuts: Int = 7)`: Slices boxes into hard cuts with split color channels.
- `neon(color: Color = Color.Unspecified)`: Flickers like a neon tube (works below API 31 on Android; no `@RequiresApi`).

## Enums and platform caveats

- `OdometerTrend`: `Auto`, `Up`, `Down`.
- `MaskSide`: `Below`, `Above`, `Left`, `Right`, `Auto`.
- `MaskCascade`: `Word`, `Line` (`Line` counts explicit newlines, not soft wraps).
- `SlotDirection`: `Up`, `Down`.
- **Android `@RequiresApi(31)` and blur fallback:** `blur()`, `smoke()`, and `MotionProperties.blur` are annotated `@RequiresApi(31)`, so calling them on an Android app with `minSdk` 24 triggers Android Lint `NewApi` unless guarded with `Build.VERSION.SDK_INT >= 31` or suppressed. At runtime, hardware canvases on API 31+ blur via `RenderEffect` in half-pixel steps capped at 64 px; software canvases and Android below API 31 still run the motion without blur. Desktop blurs via Skia on every canvas.
- **Contextual shaping:** Even with `letters = true`, scripts requiring contextual shaping (Arabic, Indic, joined emoji) stay intact.
