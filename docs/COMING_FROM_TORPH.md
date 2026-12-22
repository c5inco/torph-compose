# Coming from web torph

How Torph for Jetpack Compose (`0.5.1`) maps to upstream [torph](https://github.com/lochie/torph), and where catalogue effects differ from [the web catalogue](https://torph.lochie.me/plugins).

## API comparison

`decimals` (up to 3 fraction digits when unset), `debug`, `disabled`, `respectReducedMotion`, `cursorIndex`, and the start, complete, and cancel callbacks keep their upstream names. Import `des.c5inco.torph.plugins.*` for both built-ins and catalogue plugins.

| torph (web) | Torph for Compose | Why |
| --- | --- | --- |
| Default look | Leave `plugins` unset, or extend `standard()` | Override individual hooks while keeping the others. |
| Framework component or `MorphController.update()` | `TextMorph` composable, or `Modifier.textMorph(...)` | Compose inputs replace DOM controllers. |
| `text` / `children`: string or number | Overloads: `text: String` and `value: Number` | Kotlin overloads replace union types. |
| `duration`: milliseconds as a number | `duration: Duration`, default `400.milliseconds` | Typed Kotlin `Duration`. |
| `ease`: CSS easing string or spring params | `ease: MorphEase?` (`Curve(Easing)` or `Spring(stiffness, damping, mass)`); `cssCubicBezier("…")` helper | Compose uses typed `Easing`s. Springs run live and preserve velocity on interruption rather than baking a fixed-length CSS `linear()` curve (so `precision` is unneeded). |
| `locale`: `Intl.LocalesArgument`, default `"en"` | `locale: Locale`, default `Locale.current` | Follows the device locale by default. |
| Automatic word vs. character segmentation | `segmentation`: `AUTO` (default), `GRAPHEME`, or `WORD` | `AUTO` keeps words whole where contextual shaping requires it. Compose can fall back to word cuts above 300 segments. |
| `className`, `style`, `as` | `modifier`, `style: TextStyle`, `color` | Compose styling parameters. |
| Container size always animates | `sizeMode`: `Animate` (default) or `Snap` | `Snap` skips the per-frame layout pass for fixed-size slots. |
| Rolling digits clip at the line box (`0.15em` fade) | `clip: MorphClip` (`Default` overflows by `0.25` line height; `MorphClip.lineBox()` matches upstream) | Preserves this port's default look while offering `lineBox()` and `window()`. |
| `plugins`, `key` | `plugins = listOf(slot(), words())` | Equal options preserve a morph across recompositions. Remember plugins with capturing lambdas. |
| `element.animate` | `from { rotationY = 90f }`, `to { alpha = 0f }`, `keyframes { at(0.5f) { scale = 1.2f } }` | The engine interrupts and retargets property tracks. |
| CSS blur | `blur()`, `smoke()`, and the `blur` property require API 31 on Android | Hardware canvases use `RenderEffect` in half-pixel steps up to 64 px. Software canvases and older Android keep motion without blur. Desktop blurs via a Skia image filter on every canvas. |
| `linger`, `tween` | `lingerFraction` for deletions, or timed `TweenFrame` values | `redline()` holds removed text in layout. `countup()` runs a sequence as one morph. |
| Cutting and matching | `segmentMorph`, `diffMorph` in `:torph-core` | Plugins can claim a word, cut it into parts, or handle the entire string. |

## Where catalogue effects differ from web torph

Compose shapes text itself. Even with `letters = true`, words that require contextual shaping stay together. Torph keeps joined emoji such as 👩‍💻 intact even on older Android versions. Adjacent flags follow the platform's ICU boundaries, so 🇫🇷🇩🇪 moves together on Android 7.0.

Individual `:torph-plugins` effects also differ in the following ways:

- **`roll`, `reveal`, `flap`:** Project flat text without CSS backface culling. `reveal` and `flap` sample the turn curves. `flap` has no inset clip and flips once for a case-only change.
- **`lookalike`:** Cycles substitutes on arrival as well as on replacement.
- **`stamp`, `smoke`, `ripple`:** `stamp` shakes arriving boxes rather than the container and approximates the cubic drop with one midpoint. `smoke` interpolates drift, shear, and rotation separately. `ripple` staggers from logical text offsets.
- **`neon`, `glitch`:** `neon` uses two stepped shadows instead of three (repainting can thicken edges); its last flicker holds then fades, and the exit slide follows the morph easing. `glitch` paints the second displaced color over the first inside a local clip, reversing CSS shadow order.
- **`dissolve`, `shatter`:** `dissolve` uses hard circles of radius `0.058 em` instead of tapered dots. `shatter` moves the fragments and box together and switches to whole ink for the last 2% of assembly.
- **`scramble`, `rows`:** `scramble` preselects substitutes and spaces them evenly over each interval, so the rate is approximate, and it leaves multi-grapheme boxes intact. `rows` preserves newlines without empty row boxes and wraps to layout constraints.
- **`redline`:** Measures removals and insertions in a temporary paragraph with spaces at replacement boundaries. Marks and colors interpolate linearly without the web underline's 20% to 70% hold. Interrupting a hold caps each remaining exit track at 30% of the new duration.
