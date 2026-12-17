# Torph for Jetpack Compose

An unofficial port of [torph](https://github.com/lochie/torph) to Jetpack Compose: text that morphs between values. Characters shared between the old and new string glide to their new position, new ones fade in, removed ones fade out, and digits slide vertically by place value.

> **Personal project:** Not affiliated with or endorsed by Google or the upstream [torph](https://github.com/lochie/torph) project. See [License and attribution](#license-and-attribution).

**0.3.0 alpha (unreleased).** See the [changelog](CHANGELOG.md) and [migration guide](BREAKING_CHANGES.md) for `v0.2.0` and the [PR #9](https://github.com/c5inco/torph-compose/pull/9) preview.

```kotlin
import des.c5inco.torph.compose.TextMorph

TextMorph(text = "$1,234.50")          // change the string, get a morph
TextMorph(value = 1234.5, decimals = 2) // or hand it a number
```

![Desktop Gallery cycling through wave, odometer, flap, inflate, scramble and slot animations](docs/media/gallery.gif)

Try the [live browser Gallery](https://torph-compose.c5inco.dev) (experimental Compose Wasm), or run `./gradlew :desktop-demo:run` locally. Open any tile to edit the text, stack plugins and copy the Kotlin example.

<details>
<summary>Earlier Android recordings: numbers, words, timers and typing</summary>

| Numbers roll by place value | Shared letters glide into place |
| :---: | :---: |
| <img src="docs/media/numbers.gif" alt="A dollar amount changing, with each digit rolling vertically to its new value" width="360"> | <img src="docs/media/words.gif" alt="Hello world morphing into Hello there, Goodbye world and Hello, world 42" width="360"> |
| **Updates faster than the roll keep rolling** | **Rapid updates never snap** |
| <img src="docs/media/timer.gif" alt="A stopwatch ticking every 80 ms, its last digits rolling continuously like an odometer" width="360"> | <img src="docs/media/typing.gif" alt="A sentence being typed one character at a time, wrapping across lines" width="360"> |

These Pixel 10 Pro recordings predate the alpha. For the rolling wheel effect, use `plugins = listOf(odometer())`. The default slides directly to the next value.

</details>

## Use it in your project

This alpha is not on Maven Central. Use the same checkout for all modules. Building from source needs a Java 17 toolchain and Android SDK platform 37.1 (`ANDROID_HOME` or `local.properties`), even for the Desktop UI library.

### Option 1: `mavenLocal()`

```bash
# From the alpha checkout:
./gradlew publishLocal torphCoordinates  # install all three libraries locally and print coordinates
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

// gradle.properties in the consuming project: torphVersion=0.3.0-SNAPSHOT
// app/build.gradle.kts
val torphVersion = providers.gradleProperty("torphVersion").get()
dependencies {
    implementation("des.c5inco.torph:torph-compose:$torphVersion") // brings :torph-core
    implementation("des.c5inco.torph:torph-plugins:$torphVersion") // optional catalogue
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
- Desktop also depends on ICU4J (about 13 MB) for grapheme and dictionary word breaks; Android uses the platform's `android.icu`.
- Published as a Kotlin Multiplatform module: `torph-compose` and `torph-plugins` carry Gradle module metadata and resolve to their `-android` (AAR) or `-desktop` (JAR) artifacts. Build tools that ignore Gradle module metadata must depend on the platform artifact directly.
- `:torph-core` (`des.c5inco.torph:torph-core`) is pure Kotlin/JVM if you only want segmentation and diffing.

## Modules

| Module | What | Depends on |
| --- | --- | --- |
| `:torph-core` | Pure Kotlin/JVM: segmentation, place-value number matching, diff, spring math. Unit-tested. | nothing |
| `:torph-compose` | Kotlin Multiplatform library (Android + Desktop JVM): `TextMorph`, `rememberTextMorphState`, `Modifier.textMorph`, easing helpers, the plugin API (`morphPlugin`) and `standard()`, `groups()`, `fade()`, `numbers()`, `odometer()`, `scale()`. | core, Compose foundation/animation/ui-text |
| `:torph-plugins` | Kotlin Multiplatform library (Android + Desktop JVM): the [torph catalogue](https://torph.lochie.me/plugins) except `odometer()`, which ships in `:torph-compose`. | compose |
| `:demo` | Android Gallery and live Composer. Open the menu for the playground, examples and diagnostics. | compose, plugins, Material, Material 3 |
| `:desktop-demo` | Desktop JVM app sharing the Android Gallery and Composer. | compose, plugins, Compose Desktop |

In the Gallery, **Next** changes the text and **Replay** repeats the same transition. Select a tile to open Composer. Use **Font** to preview the same animation in Geist, Geist Mono or Bitcount Single. Back (Escape on Desktop) returns to the same grid position.

In **Plugin stack**, use **+ Add** to append a plugin, ↑ and ↓ to change its priority, or × to remove it. Tap a plugin with a disclosure arrow to tune it. Try `words()`, `wave()` and `scale()` together, then add `blur()` and move it above `wave()` to see which motion wins. The preview and copied Kotlin follow the stack from top to bottom. The copied Kotlin leaves typography to your app.

## API

```kotlin
@Composable
fun TextMorph(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = TextStyle.Default,
    color: Color = Color.Unspecified,
    ease: MorphEase? = null,          // first non-null plugin ease, else MorphEase.Curve()
    duration: Duration = 400.milliseconds,                     // ignored for MorphEase.Spring
    locale: Locale = Locale.current,  // grapheme/word boundaries and number symbols
    cursorIndex: Int? = null,         // caret matching for editable fields
    segmentation: Segmentation = Segmentation.AUTO,  // GRAPHEME | WORD | AUTO
    sizeMode: MorphSizeMode = MorphSizeMode.Animate, // or Snap for fixed slots
    clip: MorphClip = MorphClip.Default,              // how far past the line box digits roll
    disabled: Boolean = false,
    respectReducedMotion: Boolean = true,
    debug: Boolean = false,           // draw segment rects, ids, enter/exit colours
    onAnimationStart: (() -> Unit)? = null,
    onAnimationComplete: (() -> Unit)? = null,
    onAnimationCancel: (() -> Unit)? = null,
    state: TextMorphState = rememberTextMorphState(),
    plugins: List<MorphPlugin> = listOf(numbers(), groups(), fade()),
)
```

The signature spells out the default list. `TextMorph(value = amount, decimals = 2)` formats a `Number` with grouping and accepts the same motion options, except `cursorIndex`. Both overloads take `androidx.compose.ui.text.intl.Locale`.

```kotlin
import des.c5inco.torph.compose.*

TextMorph(text = title, ease = MorphEase.Curve(cssCubicBezier("cubic-bezier(0.19, 1, 0.22, 1)")))
TextMorph(text = title, ease = MorphEase.Spring(stiffness = 100f, damping = 10f, mass = 1f))
```

### Locale and numbers

Use `value` for automatic grouping and half-up rounding. Set `decimals` for a fixed precision (otherwise up to three places). For example, `TextMorph(value = 1234.5, decimals = 2, locale = androidx.compose.ui.text.intl.Locale("de-DE"))` displays `1.234,50`.

`text` does not reformat input. Match the locale to the string's separators and digits, e.g. `1.234,50 €` for `de-DE` or `١٬٢٣٤٫٥٠` for `ar-EG`. `countup()` and `trend()` expect one amount. `mask(MaskSide.Auto)` compares the first. `countup()` preserves target grouping, precision and affixes and declines malformed grouping.

### Accessibility and custom containers

`TextMorph` uses the final text returned by `whole` for its accessibility description. It reuses the layout result so reading semantics never runs the plugin again. During a tween such as `countup()`, the previous description stays in place until the final value is laid out. Use `Modifier.clearAndSetSemantics { contentDescription = label }` to supply your own description.

Changing the available width can reflow the current tween frame without restarting its clock or firing another start callback. Changing the target still interrupts the sequence.

Use one remembered state per mounted label. State is read-only: `isAnimating` is observable, while `segments`, `layoutResult` and `liveCount` are inspection snapshots. For a custom container, pass the inputs to the modifier and provide accessibility semantics for the label:

```kotlin
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import des.c5inco.torph.compose.*

// Inside a composable with title: String and style: TextStyle
val state = rememberTextMorphState()
val options = MorphOptions(snap = rememberReducedMotion())
Spacer(Modifier.semantics { contentDescription = title }.textMorph(
    state = state, text = title, style = style, options = options,
))
```

`MorphOptions` uses `java.util.Locale` (default `Locale.getDefault()`). Both entry points use an explicit ease first, then the first non-null plugin ease, then `MorphEase.Curve()`.

`TextMorph` follows reduced motion by default. Setting Android animator duration scale to zero settles an active morph. Restoring a nonzero scale animates future edits without replaying the last one. Desktop follows toolkit animation settings on Linux/X11 where available; macOS and Windows report `false`. Use `disabled = true` to always snap or `respectReducedMotion = false` to opt out.

For matching without Compose, use `segmentMorph` and `diffMorph` from `des.c5inco.torph.core`.

### Plugins

All calls use one word-first renderer. Omit `plugins` for `numbers()`, `groups()` and `fade()` in that order. **An explicit list replaces the defaults.** `emptyList()` keeps matching without plugin hooks. `standard()` bundles the default look into one plugin that owns plain text, so you can extend it and override individual phases. `groups()` scales and fades wholly replaced runs of six or more boxes together.

```kotlin
import des.c5inco.torph.compose.*
import des.c5inco.torph.plugins.*

TextMorph(text, plugins = listOf(groups(), fade()))    // treat digits as plain text
TextMorph(text, plugins = listOf(standard(), scale()))   // masked digits, fading text and a 0.95 scale
TextMorph(price, plugins = listOf(odometer()))          // turn through intermediate digits
TextMorph(text, plugins = listOf(wave()))               // from torph-plugins
```

### Write a custom plugin

For a cart label, lift new letters into place while the count slides by place value. This needs only `torph-compose`. Try changing `count` from 1 to 2: the new **s** rises and fades in.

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

`letters` requests individual letters where shaping allows. `text.enter` replaces only the plain-text arrival hook. `standard()` keeps digit motion, exits and grouped runs. `em` converts the lift to pixels. Include every captured option in `key` so equal configurations compare equal on recomposition, or remember the plugin with those inputs.

### Plugin order and hooks

Kotlin limits each block to its own DSL receiver. Set `letters` on the plugin, register `enter` inside `text`, and set `delay` inside `enter`. Endpoints and keyframes can still read the current segment: `from { offsetX = delta.x; offsetY = -em }` and `keyframes { at(0f) { scale = 0.5f } }` both work. Calling `pass()` inside `from` is a compile error. Call it in `enter` instead.

Plugin order matters:

- The first non-null `tween` wins. For each morph, all plugins run `prepare` in list order before motion hooks. Both contexts expose the configured `java.util.Locale`. `TweenContext.duration` and `TweenFrame.at` are Kotlin `Duration` values. Frame times start at the change, and the last value must match the target.
- The first plugin to claim a word cuts it. The first run claim gets a contiguous replacement before individual segments. For a segment, the first matching motion hook wins unless it calls `pass()`. If several plugins declare `kind` for the same name, only the **last** owns that kind. `animate` (including `text`) needs no ownership.
- Matching `decorate` hooks run in list order, specific kind before wildcard within each plugin. The largest `lingerFraction` determines how long removed text holds its space: `1.5f` means one and a half morph durations.

`numbers()` slides digits from above and symbols from below, with a fade. `standard()` adds a fade for plain text. `mask()` and `slot()` keep those digits and slide words through soft and hard windows respectively. A leaving segment no plugin handles disappears at once, before decorations run.

With `odometer()` and `standard()` together, the first decides how the whole figure moves, including its symbols. Use `odometer(OdometerTrend.Down)` to force a direction. Remember `mask(from = { … })` if the lambda captures state: a new callback makes a different plugin.

If you switch digit scripts mid-roll, `odometer()` keeps the wheel position but switches the destination glyph immediately. For example, a partially visible `6` becomes `٦` without a crossfade or an extra turn. A subsequent change continues from the visible rows, even if it reverses direction.

Use `morphPlugin("wheel", extends = odometer()) { … }` to customize a wheel. Kotlin delegation (`object : MorphPlugin by odometer() {}`) does not carry the internal marker used to resolve figure ownership.

Use `classify { if (it.text == "NEW") "badge" else null }` inside `morphPlugin` to route existing segments to `kind("badge")` hooks without changing matching. Keep classifiers pure. The first non-null result wins for the morph. Without hooks, a segment appears on enter, slides on persist and disappears on exit.

Set `slot = SlotInk.Figures` on a kind or on `text` and use `from(moverY = lineClear)` to move the contents separately from the box. The default, `null`, leaves the box open. Use `SlotInk.Glyphs("Åÿ")` to measure other glyphs. `SlotInk.Hard` clips at the cell edges, so `slot()` can cut off italic overhang or accents during motion, as on the web.

`slotted` describes the resolved kind for the selected hook. A primary mover declaration without a slot throws, including in keyframes. If another plugin owns the kind without a slot, the engine ignores just the mover tracks. Decorations follow that same rule and cannot set `slot`. On exit, `to` offsets are relative to the current position, while mover destinations are absolute within the window. Set `removeOnFade = true` in a primary exit to remove the segment when its alpha reaches rest at zero.

If a motion hook throws during measurement, `TextMorph` snaps to the target and rethrows the exception. If a hook fails during a scheduled tween frame, `TextMorph` logs the exception, cancels the animation and shows the final text without plugins until the next edit. Use `onAnimationCancel` to observe the cancellation.

### Clipping rolling digits

Rolling digits are drawn through a vertical clip band around the line box with faded top and bottom edges, measured in fractions of the line height:

```kotlin
TextMorph(value = count, clip = MorphClip.Default)    // 25% past the line box, 10% fade inset
TextMorph(value = count, clip = MorphClip.lineBox())  // clipped at the line box
TextMorph(value = count, clip = MorphClip.window())   // 6% inside the line box
TextMorph(value = count, clip = MorphClip(overflow = -0.1f, inset = 0.2f))
```

`overflow` sets how far past the line box a digit may draw (negative clips inside it), and `inset` sets how far inside the line box the fade completes. Use `Default` when the figure has room around it, or `lineBox()` / `window()` when a label sits tight above or below. Keep `inset > -overflow` so settled digits are not faded at their edges.

### Coming from torph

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

### Where catalogue effects differ on Android

Compose shapes the text itself. Even with `letters` enabled, words that need contextual shaping stay together. Torph keeps joined emoji such as 👩‍💻 intact even on older Android versions. Adjacent flags follow the platform's ICU boundaries, so 🇫🇷🇩🇪 moves together on Android 7.0. The following effects also differ from [the web catalogue](https://torph.lochie.me/plugins):

- `roll`, `reveal` and `flap` project flat text without CSS backface culling. `reveal` and `flap` sample the turn curves. `flap` has no inset clip and flips once for a case-only change. `lookalike` cycles substitutes on arrival as well as on replacement.
- `stamp` shakes arriving boxes rather than the container and approximates the cubic drop with one midpoint. `smoke` interpolates drift, shear and rotation separately. `ripple` staggers from logical text offsets.
- `neon` uses two stepped shadows instead of three. Repainting can thicken edges. Its last flicker holds then fades, and the exit slide follows the morph easing. `glitch` paints the second displaced color over the first inside a local clip, reversing CSS shadow order.
- `dissolve` uses hard circles of radius 0.058 em instead of tapered dots. `shatter` moves the fragments and box together and switches to whole ink for the last 2% of assembly.
- `scramble` preselects substitutes and spaces them evenly over each interval, so the rate is approximate. It leaves multi-grapheme boxes intact. `rows` preserves newlines without empty row boxes and wraps to Android constraints.
- `redline` measures removals and insertions in a temporary paragraph with spaces at replacement boundaries. Marks and colors interpolate linearly without the web underline's 20% to 70% hold. Interrupting a hold caps each remaining exit track at 30% of the new duration.

## Performance

`TextMorph` draws on one node. Eligible short labels draw a whole paragraph initially and defer segment preparation until the first edit. Measure both first display and first update. Ordinary animation frames reuse layouts; a tween such as `countup()` can require new matching and layout for each intermediate string.

- For a fixed counter slot, set `sizeMode = MorphSizeMode.Snap` to skip bounds animation without disabling text motion.
- For long labels, try `Segmentation.WORD` from `des.c5inco.torph.core` to reduce segment work. The automatic fallback above 300 segments is not a hard cap.
- Profile wheels, custom painters and blur on the target device. They can draw text multiple times. `DrawAllocationTest` checks process-wide ART allocations over 600 frames for defaults and `odometer()`. Its 16 KiB/frame ceiling is a regression guard, not a GPU or frame-time measurement.

## Building from source

Requires a JDK (uses a Java 17 toolchain) and, for Android modules, an Android SDK with platform 37.1 (`ANDROID_HOME` or `local.properties`).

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

See [docs/REGRESSION_TESTING.md](docs/REGRESSION_TESTING.md) for rendering/lifecycle coverage,
[the independent typography reference](docs/TYPOGRAPHY_REFERENCE.md) for exact rendering contracts,
and [the issue #3 implementation report](docs/DEFERRED_PREPARATION.md) for first-layout savings,
first-update tradeoffs and native-text validation.

See [docs/BENCHMARKS.md](docs/BENCHMARKS.md) for benchmark results and frame-phase breakdowns, and [docs/STATUS.md](docs/STATUS.md) for implementation status.

## License and attribution

MIT licensed. See [LICENSE](LICENSE) and [NOTICE](NOTICE).

This is an independent Kotlin port of [torph](https://torph.lochie.me) by [Lochie Axon](https://github.com/lochie) (MIT). It is a personal project by [Chris Sinco](https://github.com/c5inco) and is not affiliated with, endorsed by, or supported by Google LLC.

The ordered changes and checks on each extracted revision are recorded in
[docs/STACK_VALIDATION.md](docs/STACK_VALIDATION.md).
