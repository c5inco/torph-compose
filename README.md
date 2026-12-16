# Torph for Jetpack Compose

An unofficial port of [torph](https://github.com/lochie/torph) to Jetpack Compose: text that morphs between values. Characters shared between the old and new string glide to their new position, new ones fade in, removed ones fade out, and digits slide vertically by place value.

> **Personal project:** Not affiliated with or endorsed by Google or the upstream [torph](https://github.com/lochie/torph) project. See [License and attribution](#license-and-attribution).

**Unreleased alpha.** Moving from `v0.2.0` or the [PR #9](https://github.com/c5inco/torph-compose/pull/9) preview? See [Breaking changes](BREAKING_CHANGES.md) before upgrading.

```kotlin
import des.c5inco.torph.compose.TextMorph

TextMorph(text = "$1,234.50")          // change the string, get a morph
TextMorph(value = 1234.5, decimals = 2) // or hand it a number
```

![Desktop Gallery cycling through wave, odometer, flap, inflate, scramble and slot animations](docs/media/gallery.gif)

Run `./gradlew :desktop-demo:run` to try the Gallery. Open any tile to edit the text, stack plugins and copy the Kotlin example.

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

There is no Maven Central release yet; publish to `~/.m2/repository` or include the checkout as a composite build.

### Option 1: `mavenLocal()`

```bash
# From the alpha checkout:
./gradlew publishLocal    # installs :torph-core, :torph-compose and :torph-plugins into ~/.m2/repository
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

// app/build.gradle.kts
val torphVersion = providers.gradleProperty("torphVersion").get()
dependencies {
    implementation("des.c5inco.torph:torph-compose:$torphVersion") // brings :torph-core
    implementation("des.c5inco.torph:torph-plugins:$torphVersion") // optional catalogue
}
```

Run `./gradlew torphCoordinates` in the same checkout and set `torphVersion` in the consuming project's `gradle.properties` to the printed version. To avoid overwriting a local release, supply the same unique `-PVERSION_NAME=…` to both tasks. The `v0.2.0` tag does not contain this API.

### Option 2: Composite build

```kotlin
// settings.gradle.kts
includeBuild("libs/torph-compose")

// app/build.gradle.kts
dependencies { implementation("des.c5inco.torph:torph-compose") }
```

Note:
- Your build must match the Android Gradle Plugin version in `gradle/libs.versions.toml`.
- Point the checkout at your Android SDK via `ANDROID_HOME` or `local.properties`. Building from source needs it even if you only target Desktop, because `:torph-compose` also builds its Android target.

### Requirements

- Android (`minSdk` 24+, `compileSdk` 37+, AGP 9.1+) or Compose for Desktop (JVM 17+).
- Built against Compose Multiplatform `1.12.2` (Compose 1.12) on both targets; on Android its artifacts resolve to the matching `androidx.compose` 1.12 libraries. Depends only on `foundation`, `animation`, `ui`, and `ui-text` (not Material).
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

### Custom containers and motion settings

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

`TextMorph` follows reduced motion by default. Setting Android animator duration scale to zero settles an active morph. Restoring a nonzero scale animates future edits without replaying the last one. Desktop follows GTK animation settings on Linux/X11 where available. Use `disabled = true` to always snap or `respectReducedMotion = false` to opt out.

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

// Your own, on top of standard(): hooks declare tracks, and the engine runs and interrupts them.
val pop = morphPlugin("pop", extends = standard(), key = Unit) {
    text {
        enter {
            from(alpha = 0f, scale = 0f)
            delay = stagger(0.04f)
        }
        exit { to(alpha = 0f, scale = 0f) }
    }
}
TextMorph(text, plugins = listOf(pop))
```

Kotlin limits each block to its own DSL receiver. Set `letters` on the plugin, register `enter` inside `text`, and set `delay` inside `enter`. Endpoints and keyframes can still read the current segment: `from { offsetX = delta.x; offsetY = -em }` and `keyframes { at(0f) { scale = 0.5f } }` both work. Calling `pass()` inside `from` is a compile error. Call it in `enter` instead.

Plugin order matters:

- The first non-null `tween` wins. For each morph, all plugins run `prepare` in list order before motion hooks. Both contexts expose the configured `java.util.Locale`. `TweenContext.duration` and `TweenFrame.at` are Kotlin `Duration` values. Frame times start at the change, and the last value must match the target.
- The first plugin to claim a word cuts it. The first run claim gets a contiguous replacement before individual segments. For a segment, the first matching motion hook wins unless it calls `pass()`. If several plugins declare `kind` for the same name, only the **last** owns that kind. `animate` (including `text`) needs no ownership.
- Matching `decorate` hooks run in list order, specific kind before wildcard within each plugin. The largest `lingerFraction` determines how long removed text holds its space: `1.5f` means one and a half morph durations.

`countup()` and `trend()` expect one amount. `mask(MaskSide.Auto)` compares the first amount. Use the configured locale's separators and digits, for example `1.234,50 €` in German or `١٬٢٣٤٫٥٠` in Egyptian Arabic. `countup()` keeps the target's grouping, precision and affixes, and declines malformed grouping instead of guessing a magnitude.

Built-in and catalogue plugins compare equal when their options do, so a new list on every recomposition changes nothing; give a plugin you build with `morphPlugin` a `key`, or remember it.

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

## How it works

Per text change (never per frame):

1. The full target string is measured once with `TextMeasurer` under the incoming constraints, so line breaks and kerning match `Text`.
2. `diffMorph` pairs words, splitting changed words as needed. `numbers()` matches figures by place.
3. Each segment gets a target rect from cached boundary positions for eligible ASCII word layouts, or character bounding boxes for other text, plus a cached single-segment `TextLayoutResult`. Geometry for unchanged leading lines is reused.
4. The selected hooks describe tracks. Positions and other channels retarget from their current value and velocity.
5. The container size animates (or snaps) to the new layout size.

Per frame, one loop advances every channel. Ordinary segments draw their cached layout once. Wheels and custom painters can draw several times. Only layout and drawing read the channels, so animation does not trigger recomposition. Use `sizeMode = Snap` to skip per-frame layout passes too.

On hardware canvases, blur can reuse a recording of ordinary text. A blurred painter or rolling wheel re-records its `RenderNode` and allocates a Compose `Canvas` wrapper each frame. The software draw tests do not measure that cost.

`DrawAllocationTest` measures process-wide ART allocations over 600 animated frames. Each 16 KiB allocation buffer changes the average by about 27 bytes per frame. The 16 KiB per-frame budget for the default is a regression ceiling, not a measure of GPU cost.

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
