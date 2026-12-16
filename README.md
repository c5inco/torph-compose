# Torph for Jetpack Compose

An unofficial port of [torph](https://github.com/lochie/torph) to Jetpack Compose: text that morphs between values. Characters shared between the old and new string glide to their new position, new ones fade in, removed ones fade out, and digits slide vertically by place value.

> **Personal project:** Not affiliated with or endorsed by Google or the upstream [torph](https://github.com/lochie/torph) project. See [License and attribution](#license-and-attribution).

**0.3.0 alpha.** See the [changelog](CHANGELOG.md), the [migration guide](BREAKING_CHANGES.md) for `v0.2.0`, and the [PR #9](https://github.com/c5inco/torph-compose/pull/9) preview.

![Desktop Gallery cycling through wave, odometer, flap, inflate, scramble and slot animations](docs/media/gallery.gif)

Run `./gradlew :desktop-demo:run` to try all 32 plugins in the interactive Gallery. Open any tile to edit the text, stack plugins and copy the Kotlin snippet.

<details>
<summary>Earlier Android recordings: numbers, words, timers and typing</summary>

| Numbers roll by place value | Shared letters glide into place |
| :---: | :---: |
| <img src="docs/media/numbers.gif" alt="A dollar amount changing, with each digit rolling vertically to its new value" width="360"> | <img src="docs/media/words.gif" alt="Hello world morphing into Hello there, Goodbye world and Hello, world 42" width="360"> |
| **Updates faster than the roll keep rolling** | **Rapid updates never snap** |
| <img src="docs/media/timer.gif" alt="A stopwatch ticking every 80 ms, its last digits rolling continuously like an odometer" width="360"> | <img src="docs/media/typing.gif" alt="A sentence being typed one character at a time, wrapping across lines" width="360"> |

These Pixel 10 Pro recordings predate the alpha. For the rolling wheel effect, use `plugins = listOf(odometer())`. The default slides directly to the next value.

</details>

## Quick start

Update the string or number you pass to `TextMorph` and it animates the transition automatically:

```kotlin
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.plugins.odometer

@Composable
fun PriceDisplay(price: Double, status: String) {
    // Change the string: shared characters glide, digits slide by place value
    TextMorph(
        text = status,
        style = TextStyle(fontSize = 20.sp),
    )

    // Or pass a Number for automatic locale grouping and rounding
    TextMorph(
        value = price,
        decimals = 2,
        style = TextStyle(fontSize = 32.sp),
        plugins = listOf(odometer()),
    )
}
```

## Plugins

Plugins control how text is segmented, matched, animated and decorated. All calls use one word-first renderer:

- **Defaults:** Omitting `plugins` runs `listOf(numbers(), groups(), fade())`.
- **Replacement:** Passing an explicit `plugins` list replaces the defaults. Pass `emptyList()` to keep word-first matching with no motion hooks.
- **Imports and modules:** **6 built-in plugins** ship in `:torph-compose` and **26 catalogue plugins** ship in `:torph-plugins`. Both share the `des.c5inco.torph.plugins` package, so `import des.c5inco.torph.plugins.*` works for all of them.
- **Stacking order:** Plugins run left to right. Put figure plugins such as `odometer()` before a text effect such as `wave()` so the wheels claim numbers while the text effect animates words.

### Stacking and tuning

```kotlin
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.plugins.*
import kotlin.time.Duration.Companion.milliseconds

// Rolling odometer digits (ships in :torph-compose)
TextMorph(text = price, duration = 700.milliseconds, plugins = listOf(odometer()))
TextMorph(text = price, plugins = listOf(odometer(OdometerTrend.Down)))

// Stack plugins left to right: odometer() claims figures, wave() animates words
TextMorph(text = summary, plugins = listOf(odometer(), wave()))

// Swap whole words through a hard slot window (:torph-plugins)
TextMorph(text = status, plugins = listOf(slot(), words()))

// Keep shared segments of a file path together with default motion
TextMorph(text = filePath, plugins = listOf(tokens(), standard()))

// Directional mask that drops from above when the first figure decreases
TextMorph(
    text = headline,
    duration = 700.milliseconds,
    plugins = listOf(mask(from = MaskSide.Auto, bounce = true)),
)

// Follow each row across reorderings by a stable key
TextMorph(text = leaderboard, plugins = listOf(rows { it.substringBefore(' ') }))

// Add a subtle scale to the default look, or treat digits as plain text
TextMorph(text = title, plugins = listOf(standard(), scale(from = 0.95f)))
TextMorph(text = title, plugins = listOf(groups(), fade()))
```

### Built-in plugins (`:torph-compose`)

These ship with the core Compose library and need no extra dependency:

![Built-in plugins: odometer, numbers, standard, groups, fade and scale](docs/media/plugins-builtin.gif)

| Plugin | What it does |
| --- | --- |
| `standard()` | Bundles `numbers()`, `groups()` and `fade()` into one plugin that owns plain text, so custom plugins can extend it and override individual phases. |
| `numbers()` | Morphs figures by place value: digits drop in from above and symbols rise from below behind a soft mask. |
| `odometer(trend)` | Turns each digit place through intermediate values (`OdometerTrend.Auto`, `Up` or `Down`). |
| `groups()` | Scales and fades wholly replaced runs of six or more boxes as one shape. |
| `fade()` | Fades plain text in and out while shared characters glide with their neighbours. |
| `scale(from)` | Grows arriving text from `from` (default `0.95f`) and shrinks leaving text to it alongside other motion. |

### Plugin catalogue (`:torph-plugins`)

Add `:torph-plugins` for 26 additional Compose plugins covering numbers, matching, masks, physical motion, glyph cycling and ink effects:

![Catalogue plugins: countup, trend, mask, typewriter, glitch and neon](docs/media/plugins-catalogue.gif)

| Category | Plugin | What it does |
| --- | --- | --- |
| **Numbers & data** | `countup(time, steps)` | Counts through intermediate formatted values with grouping and precision. |
| | `trend(up, down)` | Flashes arriving ink green on an increase and red on a decrease. |
| | `reveal(stagger)` | Turns each changed place over and swaps its glyph edge-on. |
| **Matching & structure** | `words()` | Swaps changed words whole instead of matching shared letters inside them. Pair with `fade()`, `slot()` or `stamp()`. |
| | `caseless()` | Keeps a letter's box on case-only changes and pops it to the new case in place. |
| | `tokens()` | Keeps shared segments of paths and joined identifiers together. Pair with `standard()`. |
| | `rows(key)` | Tracks multi-line items by `key` as rows reorder. |
| | `redline(lingerFraction, removed, added)` | Strikes removed words and underlines additions before closing the gaps. |
| **Masks & reveals** | `mask(from, stagger, cascade, letters, bounce, clear)` | Clears old words behind their line before new ones slide in (`MaskSide.Below`, `Above`, `Left`, `Right`, `Auto`, or a lambda). |
| | `slot(direction)` | Rolls old text out one edge of a hard cell as new text enters the other (`SlotDirection.Up` or `Down`). |
| | `roll(direction)` | Rotates the whole value around a horizontal axis behind its face. |
| | `typewriter(keystroke)` | Backspaces old text from the end, then types in the new text with a caret. |
| **Playful & physical** | `wave(height, stagger)` | Drops letters in with an underdamped spring bounce and lets exits fall away. |
| | `squash(stretch, hop)` | Hops letters to new positions with squash, stretch and landing splat. |
| | `inflate(overshoot, stagger)` | Inflates letters in past full size; exits swell and pop away. |
| | `ripple(spread)` | Staggers arrivals outward from the first differing character. |
| | `stamp(lift)` | Drops new text onto the line with an impact recoil. |
| **Glyph cycling** | `flap(glyphs, flips)` | Flips through a departures-board drum of glyphs per position. |
| | `scramble(glyphs, rate, stagger)` | Decodes new text from random characters in reading order. |
| | `lookalike(families, rate)` | Cycles through visually similar glyphs before settling. |
| **Ink & atmospheric** | `blur(amount, rise, stagger)` | Rises into focus with a blur filter (API 31+ on Android; motion still runs below API 31). |
| | `smoke(rise)` | Drifts upward and disperses (API 31+ on Android for blur). |
| | `dissolve(grain)` | Breaks ink into a halftone dot screen. |
| | `shatter(spread)` | Assembles ink from polygonal shards and lets exits fall away. |
| | `glitch(colors, cuts)` | Slices boxes into hard cuts with split colour channels. |
| | `neon(color)` | Flickers like a neon tube (works below API 31 on Android). |

### Try plugins in the Gallery

Run `./gradlew :desktop-demo:run` (or install `:demo` on Android) to browse every plugin interactively:

- Use **Next** to step through sample values, **Replay** to repeat the transition, and **Font** to preview in Geist, Geist Mono or Bitcount Single.
- Select any tile to open the **Composer**. Back (Escape on Desktop) returns to the same grid position.
- In **Plugin stack**, use **+ Add** to append a plugin, **↑** and **↓** to change its priority, **×** to remove it, or tap a plugin with a disclosure arrow to tune its parameters. Try `words()`, `wave()` and `scale()` together, then add `blur()` and move it above `wave()` to see which motion wins. The preview and copied Kotlin follow the stack from top to bottom (leaving typography to your app).

### Write a custom plugin

For a cart label, lift new letters into place while the count slides by place value. This needs only `:torph-compose`. Try changing `count` from 1 to 2: the new **s** rises and fades in.

```kotlin
import androidx.compose.runtime.Composable
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.compose.morphPlugin
import des.c5inco.torph.plugins.standard

@Composable
fun CartLabel(count: Int, lift: Float = 0.3f) {
    val arrival = morphPlugin("cart-arrival", extends = standard(), key = lift) {
        letters = true
        text {
            enter {
                delay = stagger(0.04f)
                from(alpha = 0f, offsetY = em * lift)
            }
        }
    }
    val label = if (count == 1) "1 item" else "$count items"
    TextMorph(text = label, plugins = listOf(arrival))
}
```

`letters` requests individual letters where shaping allows. `text.enter` replaces only the plain-text arrival hook, while `extends = standard()` keeps digit motion, exits and grouped runs. `em` converts the lift to pixels. Include every captured option in `key` so equal configurations compare equal on recomposition, or remember the plugin with those inputs.

### Plugin order and hooks

Kotlin limits each block to its own DSL receiver: set `letters` on the plugin, register `enter` inside `text`, and set `delay` inside `enter`. Endpoints and keyframes can still read the current segment (`from { offsetX = delta.x; offsetY = -em }` and `keyframes { at(0f) { scale = 0.5f } }`). Calling `pass()` inside `from` is a compile error; call it in `enter` instead.

Plugin order decides priority:

- **Tweens and `prepare`:** The first non-null `tween` wins. For each morph, all plugins run `prepare` in list order before motion hooks. Both contexts expose the configured `java.util.Locale`. `TweenContext.duration` and `TweenFrame.at` are Kotlin `Duration` values; frame times start at the change, and the last value must match the target.
- **Claims and motion hooks:** The first plugin to claim a word cuts it, and the first run claim gets a contiguous replacement before individual segments. For a segment, the first matching motion hook wins unless it calls `pass()`. If several plugins declare `kind` for the same name, only the **last** owns that kind. `animate` (including `text`) needs no ownership.
- **Decorators and linger:** Matching `decorate` hooks run in list order, specific kind before wildcard within each plugin. The largest `lingerFraction` determines how long removed text holds its space (`1.5f` means one and a half morph durations).
- **Unhandled exits:** A leaving segment no plugin handles disappears at once, before decorations run.

<details>
<summary>Advanced plugin rules: wheels, classifiers, slots and error handling</summary>

- **Figures and wheels:** `numbers()` slides digits from above and symbols from below, with a fade. `standard()` adds a fade for plain text. `mask()` and `slot()` keep those digits and slide words through soft and hard windows respectively. With `odometer()` and `standard()` together, the first decides how the whole figure moves, including its symbols. Remember `mask(from = { … })` if the lambda captures state: a new callback makes a different plugin.
- **Mid-roll script changes and wheel extensions:** If you switch digit scripts mid-roll, `odometer()` keeps the wheel position and switches the destination glyph immediately (for example, a partially visible `6` becomes `٦` without a crossfade or extra turn); a subsequent change continues from the visible rows, even if it reverses direction. Use `morphPlugin("wheel", extends = odometer()) { … }` to customize a wheel; Kotlin delegation (`object : MorphPlugin by odometer() {}`) does not carry the internal marker used to resolve figure ownership.
- **Classifiers:** Use `classify { if (it.text == "NEW") "badge" else null }` inside `morphPlugin` to route existing segments to `kind("badge")` hooks without changing matching. Keep classifiers pure. The first non-null result wins for the morph. Without hooks, a segment appears on enter, slides on persist and disappears on exit.
- **Slots and movers:** Set `slot = SlotInk.Figures` on a kind or on `text` and use `from(moverY = lineClear)` to move contents separately from the box. The default (`null`) leaves the box open. Use `SlotInk.Glyphs("Åÿ")` to measure other glyphs. `SlotInk.Hard` clips at the cell edges, so `slot()` can cut off italic overhang or accents during motion, as on the web. `slotted` describes the resolved kind for the selected hook. A primary mover declaration without a slot throws, including in keyframes. If another plugin owns the kind without a slot, the engine ignores just the mover tracks; decorations follow the same rule and cannot set `slot`. On exit, `to` offsets are relative to the current position, while mover destinations are absolute within the window. Set `removeOnFade = true` in a primary exit to remove the segment when its alpha reaches rest at zero.
- **Error handling:** If a motion hook throws during measurement, `TextMorph` snaps to the target and rethrows the exception. If a hook fails during a scheduled tween frame, `TextMorph` logs the exception, cancels the animation and shows the final text without plugins until the next edit. Use `onAnimationCancel` to observe the cancellation.

</details>

<details>
<summary>Where catalogue effects differ on Android</summary>

Compose shapes the text itself. Even with `letters` enabled, words that need contextual shaping stay together. Torph keeps joined emoji such as 👩‍💻 intact even on older Android versions. Adjacent flags follow the platform's ICU boundaries, so 🇫🇷🇩🇪 moves together on Android 7.0. The following effects also differ from [the web catalogue](https://torph.lochie.me/plugins):

- `roll`, `reveal` and `flap` project flat text without CSS backface culling. `reveal` and `flap` sample the turn curves. `flap` has no inset clip and flips once for a case-only change. `lookalike` cycles substitutes on arrival as well as on replacement.
- `stamp` shakes arriving boxes rather than the container and approximates the cubic drop with one midpoint. `smoke` interpolates drift, shear and rotation separately. `ripple` staggers from logical text offsets.
- `neon` uses two stepped shadows instead of three. Repainting can thicken edges. Its last flicker holds then fades, and the exit slide follows the morph easing. `glitch` paints the second displaced color over the first inside a local clip, reversing CSS shadow order.
- `dissolve` uses hard circles of radius 0.058 em instead of tapered dots. `shatter` moves the fragments and box together and switches to whole ink for the last 2% of assembly.
- `scramble` preselects substitutes and spaces them evenly over each interval, so the rate is approximate. It leaves multi-grapheme boxes intact. `rows` preserves newlines without empty row boxes and wraps to Android constraints.
- `redline` measures removals and insertions in a temporary paragraph with spaces at replacement boundaries. Marks and colors interpolate linearly without the web underline's 20% to 70% hold. Interrupting a hold caps each remaining exit track at 30% of the new duration.

</details>

## Install

This alpha is not on Maven Central yet. Use the same checkout for all modules. Building from source needs a Java 17 toolchain and Android SDK platform 37.1 (`ANDROID_HOME` or `local.properties`), even for the Desktop UI library.

### Option 1: `mavenLocal()`

```bash
# From this checkout:
./gradlew publishLocal torphCoordinates  # installs all three libraries locally and prints coordinates
```

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        mavenLocal()
        google()
        mavenCentral()
    }
}

// gradle.properties in the consuming project:
// torphVersion=0.3.0

// app/build.gradle.kts
val torphVersion = providers.gradleProperty("torphVersion").get()
dependencies {
    implementation("des.c5inco.torph:torph-compose:$torphVersion") // includes :torph-core + built-in plugins
    implementation("des.c5inco.torph:torph-plugins:$torphVersion") // optional 26-plugin catalogue
}
```

If you override `-PVERSION_NAME=…`, use the printed version for `torphVersion` instead.

### Option 2: Composite build

```kotlin
// settings.gradle.kts
includeBuild("libs/torph-compose")

// app/build.gradle.kts
dependencies {
    implementation("des.c5inco.torph:torph-compose")
    implementation("des.c5inco.torph:torph-plugins") // optional catalogue
}
```

Point `includeBuild` at the checkout root. Gradle substitutes local projects by group and name, so omit versions. Match the Android Gradle Plugin in [the version catalogue](gradle/libs.versions.toml).

### Requirements

- Android (`minSdk` 24+, `compileSdk` 37+) or Compose for Desktop (JVM 17+).
- Built with AGP `9.4.1`, Kotlin `2.4.20` and Compose Multiplatform `1.12.2`. The library uses Compose foundation, animation, UI, UI text and coroutines, not Material.
- Desktop depends on ICU4J (about 13 MB) for grapheme and dictionary word breaks; Android uses the platform's `android.icu`.
- Published as Kotlin Multiplatform modules: `torph-compose` and `torph-plugins` carry Gradle module metadata and resolve to their `-android` (AAR) or `-desktop` (JAR) artifacts. Build tools that ignore Gradle module metadata must depend on the platform artifact directly.
- `:torph-core` (`des.c5inco.torph:torph-core`) is pure Kotlin/JVM if you only want segmentation and diffing.

## API

### `TextMorph`

```kotlin
@Composable
fun TextMorph(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = TextStyle.Default,
    color: Color = Color.Unspecified,
    ease: MorphEase? = null,                         // explicit -> first non-null plugin ease -> MorphEase.Curve()
    duration: Duration = 400.milliseconds,           // ignored for MorphEase.Spring
    locale: Locale = Locale.current,                 // grapheme/word boundaries and number symbols
    cursorIndex: Int? = null,                        // caret matching for editable fields
    segmentation: Segmentation = Segmentation.AUTO,  // GRAPHEME | WORD | AUTO
    sizeMode: MorphSizeMode = MorphSizeMode.Animate, // or Snap for fixed slots
    clip: MorphClip = MorphClip.Default,             // how far past the line box digits roll
    disabled: Boolean = false,
    respectReducedMotion: Boolean = true,
    debug: Boolean = false,                          // draw segment rects, ids, enter/exit colours
    onAnimationStart: (() -> Unit)? = null,
    onAnimationComplete: (() -> Unit)? = null,
    onAnimationCancel: (() -> Unit)? = null,
    state: TextMorphState = rememberTextMorphState(),
    plugins: List<MorphPlugin> = listOf(numbers(), groups(), fade()),
)
```

A numeric overload formats any `Number` with locale grouping and accepts the same options (except `cursorIndex`):

```kotlin
@Composable
fun TextMorph(
    value: Number,
    modifier: Modifier = Modifier,
    decimals: Int? = null, // fixed precision, or up to 3 fraction digits when null
    // ...same style, timing, locale, clipping, callback, state and plugins parameters
)
```

Both overloads take `androidx.compose.ui.text.intl.Locale`.

### Easing and springs

Pass `MorphEase.Curve(...)` for duration-based easing or `MorphEase.Spring(...)` for a live spring that preserves velocity on interruption. When `ease` is `null`, `TextMorph` uses the first non-null `MorphPlugin.ease` and falls back to `MorphEase.Curve()` (`MorphEasings.Default`).

```kotlin
import des.c5inco.torph.compose.MorphEase
import des.c5inco.torph.compose.MorphEasings
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.compose.cssCubicBezier
import kotlin.time.Duration.Companion.milliseconds

// Built-in easing preset + custom duration
TextMorph(
    text = title,
    ease = MorphEase.Curve(MorphEasings.EaseOutBack),
    duration = 600.milliseconds,
)

// Parse any CSS cubic-bezier() or keyword (linear, ease, ease-in, ease-out, ease-in-out)
TextMorph(
    text = title,
    ease = MorphEase.Curve(cssCubicBezier("cubic-bezier(0.19, 1, 0.22, 1)")),
)

// Live physical spring (duration is ignored)
TextMorph(
    text = title,
    ease = MorphEase.Spring(stiffness = 100f, damping = 10f, mass = 1f),
)
```

### Clipping rolling digits

Rolling and sliding digits draw through a vertical clip band around the line box with faded top and bottom edges, measured in fractions of the line height:

```kotlin
import des.c5inco.torph.compose.MorphClip
import des.c5inco.torph.compose.TextMorph

TextMorph(value = count, clip = MorphClip.Default)    // 25% past the line box, 10% fade inset
TextMorph(value = count, clip = MorphClip.lineBox())  // clipped at the line box
TextMorph(value = count, clip = MorphClip.window())   // 6% inside the line box
TextMorph(value = count, clip = MorphClip(overflow = -0.1f, inset = 0.2f))
```

`overflow` sets how far past the line box a digit may draw (negative clips inside it), and `inset` sets how far inside the line box the fade completes. Use `Default` when the figure has room around it, or `lineBox()` / `window()` when a label sits tight above or below. Keep `inset > -overflow` so settled digits are not faded at their edges.

### Locale and numbers

Use `value` for automatic grouping and half-up rounding. Set `decimals` for a fixed precision (otherwise up to three places). For example, `TextMorph(value = 1234.5, decimals = 2, locale = androidx.compose.ui.text.intl.Locale("de-DE"))` displays `1.234,50`.

`text` does not reformat input. Match `locale` to the string's separators and digits, such as `1.234,50 €` for `de-DE` or `١٬٢٣٤٫٥٠` for `ar-EG`. `countup()` and `trend()` expect one amount; `mask(MaskSide.Auto)` compares the first. `countup()` preserves target grouping, precision and affixes and declines malformed grouping.

### Accessibility, reduced motion and custom containers

`TextMorph` uses the final text returned by `whole` for its accessibility description and reuses the layout result so reading semantics never reruns the plugin. During a tween such as `countup()`, the previous description stays in place until the final value is laid out. Use `Modifier.clearAndSetSemantics { contentDescription = label }` to supply your own description.

Changing the available width can reflow the current tween frame without restarting its clock or firing another start callback. Changing the target still interrupts the sequence.

`TextMorph` follows reduced motion by default. Setting Android animator duration scale to zero settles an active morph; restoring a nonzero scale animates future edits without replaying the last one. Desktop follows toolkit animation settings on Linux/X11 where available; macOS and Windows report `false`. Use `disabled = true` to always snap or `respectReducedMotion = false` to opt out.

Use one remembered state per mounted label. `TextMorphState` is read-only: `isAnimating` is observable, while `segments`, `layoutResult` and `liveCount` are inspection snapshots. For a custom container, apply `Modifier.textMorph` directly and provide accessibility semantics for the label:

```kotlin
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import des.c5inco.torph.compose.MorphOptions
import des.c5inco.torph.compose.rememberReducedMotion
import des.c5inco.torph.compose.rememberTextMorphState
import des.c5inco.torph.compose.textMorph

@Composable
fun CustomMorphLabel(title: String, style: TextStyle) {
    val state = rememberTextMorphState()
    val options = MorphOptions(snap = rememberReducedMotion())
    Spacer(
        Modifier
            .semantics { contentDescription = title }
            .textMorph(state = state, text = title, style = style, options = options),
    )
}
```

`MorphOptions` uses `java.util.Locale` (default `Locale.getDefault()`). Both `TextMorph` and `Modifier.textMorph` resolve easing in the same order: explicit `ease`, first non-null plugin `ease`, then `MorphEase.Curve()`.

For matching without Compose, use `segmentMorph` and `diffMorph` from `des.c5inco.torph.core`.

## Coming from torph

`decimals` (up to 3 fraction digits when unset), `debug`, `disabled`, `respectReducedMotion`, `cursorIndex` and the start, complete and cancel callbacks keep their upstream names. Import `des.c5inco.torph.plugins.*` for both built-ins and catalogue plugins.

| torph | here | why |
| --- | --- | --- |
| Default look | Leave `plugins` unset, or extend `standard()` | Override individual hooks while keeping the others. |
| Framework component or `MorphController.update()` | `TextMorph` composable, or `Modifier.textMorph(state = state, text = title, style = style, options = options)` | Compose inputs replace DOM controllers. |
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
| CSS blur | `blur()`, `smoke()` and the blur property require API 31 on Android | Hardware canvases use `RenderEffect` in half-pixel steps up to 64 px. Software canvases and older Android keep the motion without blur. Desktop blurs through a Skia image filter on every canvas. |
| `linger`, `tween` | `lingerFraction` for deletions, or timed `TweenFrame` values | `redline()` holds removed text in the layout. `countup()` runs a sequence as one morph. |
| Cutting and matching | `segmentMorph`, `diffMorph` in `torph-core` | Plugins can claim a word, cut it into parts or handle the entire string. |

## Performance

`TextMorph` draws on one node. Eligible short labels draw a whole paragraph initially and defer segment preparation until the first edit. Measure both first display and first update. Ordinary animation frames reuse layouts; a tween such as `countup()` can require new matching and layout for each intermediate string.

- For a fixed counter slot, set `sizeMode = MorphSizeMode.Snap` to skip bounds animation without disabling text motion.
- For long labels, try `Segmentation.WORD` from `des.c5inco.torph.core` to reduce segment work. The automatic fallback above 300 segments is not a hard cap.
- Profile wheels, custom painters and blur on the target device. They can draw text multiple times. `DrawAllocationTest` checks process-wide ART allocations over 600 frames for defaults and `odometer()`. Its 16 KiB/frame ceiling is a regression guard, not a GPU or frame-time measurement.

## Modules and building from source

| Module | What | Depends on |
| --- | --- | --- |
| `:torph-core` | Pure Kotlin/JVM: segmentation, place-value number matching, diff, spring math. Unit-tested. | nothing |
| `:torph-compose` | Kotlin Multiplatform library (Android + Desktop JVM): `TextMorph`, `rememberTextMorphState`, `Modifier.textMorph`, easing helpers, the plugin API (`morphPlugin`) and 6 built-in plugins (`standard`, `groups`, `fade`, `numbers`, `odometer`, `scale`). | core, Compose foundation/animation/ui-text |
| `:torph-plugins` | Kotlin Multiplatform library (Android + Desktop JVM): 26 optional plugins for numbers, matching, masks, motion, glyph cycling and ink effects. | compose |
| `:demo` | Android Gallery and live Composer. Open the menu for the playground, examples and diagnostics. | compose, plugins, Material, Material 3 |
| `:desktop-demo` | Desktop JVM app sharing the Android Gallery and Composer. | compose, plugins, Compose Desktop |

Building from source requires a JDK (uses a Java 17 toolchain) and, for Android modules, an Android SDK with platform 37.1 (`ANDROID_HOME` or `local.properties`).

| Command | What it does |
| --- | --- |
| `./gradlew torphCoordinates` | Print the Maven coordinates this checkout publishes. |
| `./gradlew publishLocal` | Build the three libraries into `~/.m2/repository`. |
| `./gradlew :torph-core:test` | Core unit tests (pure JVM, no SDK needed). |
| `./gradlew :torph-compose:desktopTest` | Compose UI and rendering tests on Desktop (headless JVM, no emulator needed). |
| `./gradlew :torph-plugins:desktopTest` | Catalogue plugin tests on Desktop. |
| `./gradlew :torph-compose:assembleRelease` | Build the Android library AAR. |
| `./gradlew :demo:installDebug` | Install the demo app on a connected device or emulator. |
| `./gradlew :desktop-demo:run` | Open the Gallery on Desktop. |
| `./gradlew :desktop-demo:test` | Run the shared Gallery and Composer interaction tests headlessly. |
| `./gradlew :torph-compose:connectedDebugAndroidTest` | Compose instrumentation tests (includes `DrawAllocationTest`). |
| `./gradlew :benchmark:connectedBenchmarkAndroidTest` | Macrobenchmarks (long text, number rolling, interruption, multi-line reflow). |

Additional docs: [regression testing](docs/REGRESSION_TESTING.md), [independent typography reference](docs/TYPOGRAPHY_REFERENCE.md), [deferred preparation report](docs/DEFERRED_PREPARATION.md), [benchmarks](docs/BENCHMARKS.md), [implementation status](docs/STATUS.md) and [stack validation](docs/STACK_VALIDATION.md).

## License and attribution

MIT licensed. See [LICENSE](LICENSE) and [NOTICE](NOTICE).

This is an independent Kotlin port of [torph](https://torph.lochie.me) by [Lochie Axon](https://github.com/lochie) (MIT). It is a personal project by [Chris Sinco](https://github.com/c5inco) and is not affiliated with, endorsed by, or supported by Google LLC.
