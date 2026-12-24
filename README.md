# Torph for Jetpack Compose

An unofficial port of [torph](https://github.com/lochie/torph) to Jetpack Compose: text that morphs between values. Characters shared between the old and new string glide to their new position, new ones fade in, removed ones fade out, and digits slide vertically by place value.

> **Personal project:** Not affiliated with or endorsed by Google or the upstream [torph](https://github.com/lochie/torph) project. See [License and attribution](#license-and-attribution).

**0.5.1.** See the [changelog](CHANGELOG.md) and [migration guide](BREAKING_CHANGES.md).

![Desktop Gallery cycling through wave, odometer, flap, inflate, scramble and slot animations](docs/media/gallery.gif)

Try the [live browser Gallery](https://torph-compose.c5inco.dev) (experimental Compose Wasm), or run `./gradlew :desktop-demo:run` locally to try all 32 plugins and stack them. Open any tile to edit the text and copy the Kotlin snippet.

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

// Rolling odometer digits (:torph-compose)
TextMorph(text = price, duration = 700.milliseconds, plugins = listOf(odometer()))

// Stack left to right: odometer() claims figures, wave() animates words
TextMorph(text = summary, plugins = listOf(odometer(), wave()))

// Swap whole words through a hard slot window (:torph-plugins)
TextMorph(text = status, plugins = listOf(slot(), words()))

// Directional mask that drops from above when the first figure decreases
TextMorph(
    text = headline,
    duration = 700.milliseconds,
    plugins = listOf(mask(from = MaskSide.Auto, bounce = true)),
)

// Follow reordered rows by key, or keep path tokens together with default motion
TextMorph(text = leaderboard, plugins = listOf(rows { it.substringBefore(' ') }))
TextMorph(text = filePath, plugins = listOf(tokens(), standard()))

// Add a subtle scale to defaults, or treat digits as plain text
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
| | `typewriter(keystroke)` | Slides matched text, backspaces unmatched letters in reverse order, then types new letters with a caret. |
| **Playful & physical** | `wave(height, stagger)` | Drops letters in with an underdamped spring bounce and lets exits fall away. |
| | `squash(stretch, hop)` | Hops letters to new positions with squash, stretch and landing splat. |
| | `inflate(overshoot, stagger)` | Inflates letters in past full size; exits swell and pop away. |
| | `ripple(spread)` | Staggers arrivals outward from the first differing character. |
| | `stamp(lift)` | Drops new text onto the line with an impact recoil. |
| **Glyph cycling** | `flap(glyphs, flips)` | Flips through a departures-board drum of glyphs per position. Pass `flap("0123456789")` for figures that shouldn't turn through letters. |
| | `scramble(glyphs, rate, stagger)` | Decodes new text from random characters in reading order. |
| | `lookalike(families, rate)` | Cycles through visually similar glyphs before settling. |
| **Ink & atmospheric** | `blur(amount, rise, stagger)` | Rises into focus with a blur filter (API 31+ on Android; motion still runs below API 31). |
| | `smoke(rise)` | Drifts upward and disperses (API 31+ on Android for blur). |
| | `dissolve(grain)` | Breaks ink into a halftone dot screen. |
| | `shatter(spread)` | Assembles ink from polygonal shards and lets exits fall away. |
| | `glitch(colors, cuts)` | Slices boxes into hard cuts with split colour channels. |
| | `neon(color)` | Flickers like a neon tube (works below API 31 on Android). |

### Backspace to the first edit

`typewriter()` can keep a shared suffix: changing “Hello world” to “Goodbye world” can slide “world” into place. To retype everything after the first difference, reuse IDs only for the common prefix. Keep the plugin stable across edits and use Torph's cut ranges so emoji and letters that shape together stay intact.

```kotlin
import des.c5inco.torph.compose.morphPlugin
import des.c5inco.torph.core.MorphSegment
import des.c5inco.torph.core.pluginCutRanges
import des.c5inco.torph.plugins.typewriter

private val prefixTypewriter = morphPlugin("prefix-typewriter", extends = typewriter()) {
    whole { value, ctx ->
        var inPrefix = true
        pluginCutRanges(value, ctx.locale).mapIndexed { index, range ->
            val unit = value.substring(range)
            val old = ctx.previous.getOrNull(index)
            inPrefix = inPrefix && old?.text == unit
            MorphSegment(if (inPrefix) checkNotNull(old).id else ctx.id(), unit)
        }
    }
}
```

Pass `plugins = listOf(prefixTypewriter)` to `TextMorph`. `pluginCutRanges` uses the core segmenter. Compose validates the cuts with the platform's ICU implementation. If they disagree on a boundary, Torph falls back to normal matching, so test your input scripts on your target platforms.

### Write a custom plugin

Lift arriving letters into place while keeping default digit motion, exits and grouped runs (needs only `:torph-compose`):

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

Include captured parameters in `key` (or `remember` the plugin) so equal configurations compare equal across recompositions. See [docs/PLUGINS.md](docs/PLUGINS.md) for DSL receivers, hook priority, wheels, classifiers, slots and error handling, and [docs/COMING_FROM_TORPH.md](docs/COMING_FROM_TORPH.md) for differences from web torph.

## Install

Not on Maven Central yet. Prebuilt `0.5.1` artifacts are published to a GitHub Pages Maven repository, or you can build from source via `mavenLocal()` or a composite build.

### Option 1: GitHub Pages Maven

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://c5inco.github.io/torph-compose/maven") }
    }
}

// app/build.gradle.kts
dependencies {
    implementation("des.c5inco.torph:torph-compose:0.5.1") // includes :torph-core + built-in plugins
    implementation("des.c5inco.torph:torph-plugins:0.5.1") // optional 26-plugin catalogue
}
```

### Option 2: `mavenLocal()` (from source)

Building from source needs a Java 17 toolchain and Android SDK platform 37.1 (`ANDROID_HOME` or `local.properties`), even for the Desktop UI library. Use the same checkout for all modules.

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
// torphVersion=0.5.1

// app/build.gradle.kts
val torphVersion = providers.gradleProperty("torphVersion").get()
dependencies {
    implementation("des.c5inco.torph:torph-compose:$torphVersion") // includes :torph-core + built-in plugins
    implementation("des.c5inco.torph:torph-plugins:$torphVersion") // optional 26-plugin catalogue
}
```

If you override `-PVERSION_NAME=…`, use the printed version for `torphVersion` instead.

### Option 3: Composite build (from source)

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

- Android (`minSdk` 24+, `compileSdk` 37+) or Compose for Desktop (JVM 17+). Built with AGP `9.4.1`, Kotlin `2.4.20` and Compose Multiplatform `1.12.2` (no Material dependency).
- Published as Kotlin Multiplatform modules (`-android` AAR / `-desktop` JAR via Gradle module metadata). Desktop pulls in ICU4J (~13 MB); Android uses `android.icu`.
- `:torph-core` (`des.c5inco.torph:torph-core`) is pure Kotlin/JVM if you only want `segmentMorph` and `diffMorph`.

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
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Clip,
    autoSize: MorphAutoSize? = null,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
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

Both overloads also provide draw-phase `ColorProducer` variants (`color: ColorProducer`) that redraw animated colors without recomposition or relayout; returning `Color.Unspecified` falls back to the selected style's color or brush (including a merged `MorphAutoSize.Styles` rung). `TextStyle.brush` gradients span the full paragraph continuously at rest and during multi-line morphs when all active segments share the same brush and alpha and no `style.shadow`, `style.background`, or custom segment painter is active.

Both `TextMorph` and `Modifier.textMorph` emit `FirstBaseline` and `LastBaseline` alignment lines (`Modifier.alignByBaseline()`). Transitions with a truncated endpoint (`maxLines`, `TextOverflow.Ellipsis`, or non-`Visible` overflow) snap cleanly and resume morphing when text fits; `TextOverflow.Visible` continues morphing past bounds.

Starting in 0.5.1, `TextStyle.textAlign` aligns each line inside the measured width. For example, use `Modifier.fillMaxWidth()` with `TextStyle(textAlign = TextAlign.Center)` to center a label across its parent. Remove any [manual offsets](BREAKING_CHANGES.md#051) that compensated for the previous placement.

Both overloads take `androidx.compose.ui.text.intl.Locale`. `value` formats with locale grouping and half-up rounding; `text` keeps your string verbatim, so match `locale` to its separators and digits (for example `1.234,50 €` with `de-DE` or `١٬٢٣٤٫٥٠` with `ar-EG`).

### Smooth auto-sizing

Give a label bounded width or height and let Torph choose the best fit using one of three `MorphAutoSize` strategies:

```kotlin
// Continuous sp range (defaults: 12.sp..112.sp in 0.25.sp steps)
TextMorph(
    text = balance,
    modifier = Modifier.width(220.dp),
    maxLines = 1,
    autoSize = MorphAutoSize.StepBased(16.sp, 64.sp, 1.sp),
)

// Discrete sp presets (normalized to ascending unique order)
TextMorph(
    text = price,
    modifier = Modifier.width(220.dp),
    maxLines = 1,
    autoSize = MorphAutoSize.Presets(listOf(14.sp, 18.sp, 24.sp, 32.sp, 48.sp)),
)

// Priority-ordered TextStyle ladder (preferred first, fallback last)
TextMorph(
    text = headline,
    modifier = Modifier.width(240.dp).heightIn(max = 88.dp),
    maxLines = 2,
    autoSize = MorphAutoSize.Styles(
        listOf(
            MaterialTheme.typography.displayMedium,
            MaterialTheme.typography.headlineLarge,
            MaterialTheme.typography.headlineSmall,
            MaterialTheme.typography.titleMedium,
        ),
    ),
)
```

`StepBased` and `Presets` binary-search finite positive `sp` sizes and override `style.fontSize`. `Styles` scans candidates in order and merges each over the caller's base `TextStyle` (`base.merge(step)`), letting paired attributes like `lineHeight`, `letterSpacing`, and `fontWeight` step down together (each candidate's `fontSize` must be unspecified or finite positive `sp`; explicit `TextMorph(color = ...)` and `ColorProducer` keep precedence over step colors/brushes). All strategies fit the rendered text after plugin transformations. Like `BasicText`, `minLines` reserves space up to the parent's height limit without shrinking the text to fit empty lines; if the smallest size or last style still overflows, `overflow` applies. `Modifier.textMorph` takes the same setting through `MorphOptions(autoSize = …)`.

When text changes, matching segments scale around their baselines while they move. Exits keep their old size and arrivals use the target size. `sizeMode = MorphSizeMode.Snap` snaps only the container bounds. A change to constraints alone refits immediately. `onTextLayout` reports the selected paragraph, never search probes or intermediate scales.

### Easing and springs

Pass `MorphEase.Curve(...)` for duration-based easing or `MorphEase.Spring(...)` for a live spring that preserves velocity on interruption. When `ease` is `null`, `TextMorph` uses the first non-null plugin `ease` and falls back to `MorphEase.Curve()`.

```kotlin
import des.c5inco.torph.compose.*
import kotlin.time.Duration.Companion.milliseconds

TextMorph(text = title, ease = MorphEase.Curve(MorphEasings.EaseOutBack), duration = 600.milliseconds)
TextMorph(text = title, ease = MorphEase.Curve(cssCubicBezier("cubic-bezier(0.19, 1, 0.22, 1)")))
TextMorph(text = title, ease = MorphEase.Spring(stiffness = 100f, damping = 10f, mass = 1f))
```

### Clipping rolling digits

Rolling and sliding digits draw through a vertical clip band around the line box with faded edges, measured in fractions of the line height (`overflow` extends past the line box; `inset` sets where the fade finishes inside it; keep `inset > -overflow`):

```kotlin
import des.c5inco.torph.compose.MorphClip
import des.c5inco.torph.compose.TextMorph

TextMorph(value = count, clip = MorphClip.Default)    // 25% past the line box, 10% fade inset
TextMorph(value = count, clip = MorphClip.lineBox())  // clipped at the line box
TextMorph(value = count, clip = MorphClip.window())   // 6% inside the line box
```

### Accessibility, reduced motion and custom containers

- **Semantics:** `TextMorph` and `Modifier.textMorph` expose `SemanticsProperties.Text` and `GetTextLayoutResult` for the final laid-out text (after `whole` transforms, holding the previous label during tweens like `countup()`). Override with `Modifier.clearAndSetSemantics`.
- **Reduced motion:** Observed live by default (Android animator scale `0`, or Linux/X11 toolkit animation settings; macOS/Windows report `false`). Other animator scales don't change morph speed. Pass `disabled = true` to always snap or `respectReducedMotion = false` to opt out.
- **Custom containers:** `rememberTextMorphState()` is read-only (`isAnimating` is observable; `segments`, `layoutResult` and `liveCount` are snapshots). Attach one state per mounted label with `Modifier.textMorph` (whose `MorphOptions` uses `java.util.Locale`):

```kotlin
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import des.c5inco.torph.compose.*

@Composable
fun CustomMorphLabel(title: String, style: TextStyle) {
    val state = rememberTextMorphState()
    val options = MorphOptions(snap = rememberReducedMotion())
    Spacer(Modifier.textMorph(state = state, text = title, style = style, options = options))
}
```

## Modules and building from source

| Module | What | Depends on |
| --- | --- | --- |
| `:torph-core` | Pure Kotlin/JVM: segmentation, place-value number matching, diff, spring math. | nothing |
| `:torph-compose` | KMP (Android + Desktop): `TextMorph`, `Modifier.textMorph`, easing, `morphPlugin`, and 6 built-in plugins. | core, Compose foundation/animation/ui-text |
| `:torph-plugins` | KMP (Android + Desktop): 26 optional plugins for numbers, matching, masks, motion, glyph cycling and ink effects. | compose |
| `:demo` | Android Gallery, Composer, playground, examples and diagnostics. | compose, plugins, Material 3 |
| `:desktop-demo` | Desktop JVM app sharing the Android Gallery and Composer. | compose, plugins, Compose Desktop |

| Command | What it does |
| --- | --- |
| `./gradlew publishLocal torphCoordinates` | Install the three libraries into `~/.m2/repository` and print coordinates. |
| `./gradlew :desktop-demo:run` | Open the interactive Gallery and Composer on Desktop. |
| `./gradlew :demo:installDebug` | Install the demo app on a connected Android device or emulator. |
| `./gradlew :torph-core:test` | Pure-JVM core unit tests (no Android SDK needed). |
| `./gradlew :torph-compose:desktopTest :torph-plugins:desktopTest :desktop-demo:test` | Headless Compose, plugin and Gallery tests on Desktop JVM. |
| `./gradlew :torph-compose:connectedDebugAndroidTest` | Android instrumentation suite (parity, typography, plugins, allocation guard). |

See [CONTRIBUTING.md](CONTRIBUTING.md) for development notes and [docs/BENCHMARKS.md](docs/BENCHMARKS.md) for Macrobenchmarks.

## Documentation

- [Plugin authoring](docs/PLUGINS.md): DSL receivers, easing and springs, hook priority, wheels, classifiers, slots and error handling.
- [Coming from web torph](docs/COMING_FROM_TORPH.md): API comparison with upstream `lochie/torph` and catalogue effect differences.
- [Rendering internals](docs/RENDERING.md): word-first pipeline, shared layout cache, bidi geometry, deferred preparation and performance tips.
- [Benchmarks](docs/BENCHMARKS.md): Macrobenchmarks, Baseline Profile and draw-allocation guard.
- [Regression testing](docs/REGRESSION_TESTING.md) and [Typography reference](docs/TYPOGRAPHY_REFERENCE.md): test suites, differential harness and `BasicText` pixel oracle.
- [Status](docs/STATUS.md): `0.5.1` implementation status and out-of-scope items.
- [Agent skill](.agents/skills/using-torph-compose/SKILL.md): copy `.agents/skills/using-torph-compose` into your project's `.agents/skills/` or `~/.config/agents/skills/` (or install with `amp skill add c5inco/torph-compose/.agents/skills/using-torph-compose`) for agent-ready `0.5.1` API and plugin guidance.

## License and attribution

MIT licensed. See [LICENSE](LICENSE) and [NOTICE](NOTICE).

This is an independent Kotlin port of [torph](https://torph.lochie.me) by [Lochie Axon](https://github.com/lochie) (MIT). It is a personal project by [Chris Sinco](https://github.com/c5inco) and is not affiliated with, endorsed by, or supported by Google LLC.
