# Torph plugins

Import `des.c5inco.torph.plugins.*`. Calls show defaults. Use `androidx.compose.ui.unit.em` and `kotlin.time.Duration.Companion.milliseconds`.

## Built into torph-compose

- `standard()` bundles `numbers()` (place-value slides), `groups()` (scales replaced runs of 6+ boxes) and `fade()` (prose). `numbers()` alone doesn't fade prose.
- `odometer(trend = OdometerTrend.Auto)` rolls digits and fades prose. `Up` and `Down` force direction. Add `groups()` for run scaling.
- `scale(from = 0.95f)` decorates arrivals and exits; pair with motion.

## Matching and data (all remaining plugins require torph-plugins)

- `listOf(words(), slot())` swaps every changed word whole. `listOf(slot(), words())` keeps numeric place matching. `words()` alone supplies no motion.
- `listOf(tokens(), standard())` preserves shared path and identifier parts. `caseless()` keeps boxes across case changes.
- `rows(key = { it })` tracks reordered lines. Return a unique ID per line.
- `redline(lingerFraction = 1.5f, removed = Color(0xffff6b6b), added = Color(0xff6bdc8b))` strikes deletions and underlines additions before gaps close.
- `countup(time = 1000.milliseconds, steps = 24)` tweens one formatted amount, preserving affixes and precision; declines malformed grouping.
- `trend(up = Color(0xff4ade80), down = Color(0xffff6b6b))` colors arriving ink for one amount. Both `trend` and `countup` extend `standard()`.
- `reveal(stagger = 0.08f)` flips by position, claiming prose too.

## Masks and flips

- `mask(from = MaskSide.Below, stagger = 0.04f, cascade = MaskCascade.Word, letters = false, bounce = false, clear = 0.25f)` clears old words before sliding in replacements. `from` also accepts `Above`, `Left`, `Right`, `Auto` (above when the first figure decreases) or `(MorphPrepareContext) -> MaskSide`. `MaskCascade.Line` counts newlines, not soft wraps. Contextually shaped scripts and joined emoji stay intact even with `letters`.
- `slot(direction = SlotDirection.Up)` uses hard cells; `roll(direction = SlotDirection.Up)` rotates the whole value. Both accept `Down`.
- `typewriter(keystroke = 45.milliseconds)` slides matched text. Only unmatched exits backspace, last first, then new letters type with a caret.

## Letter motion and cycling

- `wave(height = 0.6.em, stagger = 0.12f)` drops letters with a spring (320 stiffness, 14 damping).
- `squash(stretch = 0.5f, hop = 0.6.em)` hops; `inflate(overshoot = 0.2f, stagger = 0.1f)` swells.
- `ripple(spread = 0.06f)` spreads from the first difference; `stamp(lift = 1.8f)` lands with recoil.
- `flap(glyphs = " ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789:", flips = 6)` cycles a departures drum.
- `scramble(glyphs = "abcdefghijklmnopqrstuvwxyz0123456789", rate = 40.milliseconds, stagger = 0.08f)` randomizes single graphemes.
- `lookalike(rate = 45.milliseconds)` cycles similar glyphs. Optional first argument `families: List<String>` replaces Latin and digit families.

## Ink

- `blur(amount = 0.1.em, rise = 0.35.em, stagger = 0.15f)` rises into focus. Its spring (265 stiffness, 32.6 damping) ignores morph duration unless you override `ease` with a curve.
- `smoke(rise = 1.4f)` disperses. Both blur effects require Android API 31 and hardware for filtering; otherwise only motion remains. Desktop uses Skia.
- `dissolve(grain = 0.3f)` uses halftone dots; `shatter(spread = 0.5f)` uses shards.
- `glitch(colors = Color(0xffff2a6d) to Color(0xff05d9e8), cuts = 7)` splits channels. `neon(color = Color.Unspecified)` flickers even below API 31.
