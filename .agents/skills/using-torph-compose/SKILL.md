---
name: using-torph-compose
description: "Adds or migrates morphing text in Jetpack Compose and Compose Desktop with Torph. Use for TextMorph, Modifier.textMorph, rolling counters, MorphAutoSize, Torph layout, color and semantics, MorphEase, torph-plugins effects or custom morphPlugin hooks. Skip static Text and web/JS Torph."
license: MIT
---

# Torph for Compose 0.5.1

Pass changing content directly to `TextMorph`. Use `text = label` for an already formatted string or `value = amount` for locale grouping and optional half-up rounding. Match the locale to the string's separators and digits. `TextMorph` uses `androidx.compose.ui.text.intl.Locale` (default `Locale.current`); `MorphOptions` and core APIs use `java.util.Locale`.

```kotlin
import androidx.compose.ui.text.intl.Locale
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.plugins.odometer

TextMorph(value = amount, decimals = 2, locale = Locale("en-US"), plugins = listOf(odometer()))
```

## Install

For Android (minSdk 24+, compileSdk 37+) or Desktop (JVM 17+), add the GitHub Pages Maven repo alongside Google and Maven Central:

```kotlin
// settings.gradle.kts, inside dependencyResolutionManagement.repositories
maven { url = uri("https://c5inco.github.io/torph-compose/maven") }

// Module dependencies
implementation("des.c5inco.torph:torph-compose:0.5.1") // includes core and built-ins
implementation("des.c5inco.torph:torph-plugins:0.5.1") // only for catalogue effects
```

Import UI and DSL types from `des.c5inco.torph.compose`, all plugins from `des.c5inco.torph.plugins`, and `Segmentation`, `MorphSegment`, `TweenFrame`, `segmentMorph` and `diffMorph` from `des.c5inco.torph.core`. For JVM use without Compose, depend on `des.c5inco.torph:torph-core:0.5.1` alone.

## Choose motion

`plugins` **replaces** `listOf(numbers(), groups(), fade())`. These built-ins slide digits directly, scale replaced runs of 6+ boxes, and fade prose. `standard()` bundles them. The other built-ins are `odometer()` for rolling through intermediate digits and `scale(from = 0.95f)` to layer over motion. `emptyList()` keeps word-first matching without motion hooks.

- Read `reference/catalogue.md` for effect selection, signatures, ordering and platform limits. Order matters: `listOf(odometer(), wave())` lets the wheel claim figures before the prose effect. Guard `blur()` and `smoke()` on Android API 31+.
- `ease` applies to the whole morph: explicit argument, then first non-null plugin ease, then `MorphEase.Curve()` (ease-out-expo). Use `ease = MorphEase.Curve(MorphEasings.EaseOut)` with `duration = 600.milliseconds` (`kotlin.time.Duration.Companion.milliseconds`) for fixed timing, or `MorphEase.Curve(cssCubicBezier("cubic-bezier(0.19, 1, 0.22, 1)"))`. A live `MorphEase.Spring(stiffness = 280f, damping = 18f)` ignores morph duration.
- Read `reference/custom-plugins.md` before writing `morphPlugin` hooks. It covers keys, inherited run claims, per-track timing, slots and painters. `tween { from, to, context -> ... }` generates strings, not easing. For factories capturing lambdas such as `rows` or `mask`, remember the plugin keyed by its inputs.
- Try built-in matching before writing `whole`. With `letters = true`, all six letters persist and slide in SILENT → LISTEN. For custom cuts, use shaping-safe ranges, never Kotlin `Char`; invalid cuts silently fall back.
- The incoming plugin list handles exits too. Choose departures from the old label via `prepare { it.fromText }` and read `state` in `exit`.

## Fit and paint text

Constrain the host and set `maxLines` to the intended line count. Both entry points support `softWrap`, `1 <= minLines <= maxLines`, `overflow`, baseline alignment and `onTextLayout` (selected paragraph only). `minLines` reserves height. Truncated endpoints snap; `TextOverflow.Visible` allows motion outside bounds.

Choose `autoSize` based on what can change:

- A range: `MorphAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 64.sp, stepSize = 1.sp)` (min ≤ max, step ≥ 0.0001.sp).
- Discrete sizes: `MorphAutoSize.Presets(listOf(16.sp, 24.sp, 32.sp))`. Both size strategies take finite positive `sp` and override `style.fontSize` with the largest fitting size. Presets sorts and deduplicates a nonempty list.
- A type scale: `MorphAutoSize.Styles(listOf(type.headlineLarge, type.titleMedium))` tries `base.merge(step)` in supplied order so line height, tracking and weight can change together. Supply at least one style with each font size unspecified or finite positive `sp`.

If nothing fits, `overflow` applies at the smallest size or last style. Matching segments scale around their baselines. `sizeMode = MorphSizeMode.Snap` snaps only container bounds, useful for fixed slots. To adjust digit clipping use `clip = MorphClip.lineBox()` or `MorphClip.window()`; custom clips require `inset > -overflow`.

- Change layout styles like `letterSpacing` once with the text. Animating them every frame can snap the layout and cancel the morph.
- Put persistent styling in `style` or `color`. A plugin's `draw` painter disappears when `effect` settles at zero.
- For expensive ink on phrases or long paragraphs, try `segmentation = Segmentation.WORD` to paint fewer boxes. Benchmark frame times on the same transitions; fewer boxes aren't always faster.

For per-frame tint, import `androidx.compose.ui.graphics.ColorProducer` and pass `color = ColorProducer { tintState.value }` so the read happens at draw time. Explicit color wins over the selected style's color or brush; `Color.Unspecified` restores it. Continuous paragraph gradients require shared brush and alpha across active segments, without shadows, backgrounds or custom painters.

## Custom hosts and accessibility

`TextMorph` observes reduced motion automatically. On a custom host, set `snap` explicitly and put layout and motion options in `MorphOptions`. Name callbacks because `color` and `onTextLayout` precede them.

```kotlin
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.Modifier
import des.c5inco.torph.compose.*

Spacer(Modifier.textMorph(
    state = rememberTextMorphState(),
    text = label,
    options = MorphOptions(snap = rememberReducedMotion()),
    onAnimationComplete = onDone,
))
```

Use one read-only `TextMorphState` per node. Observe `isAnimating`; `segments`, `layoutResult` and `liveCount` are snapshots. Both APIs expose `Text` and `GetTextLayoutResult` semantics. Test with `onNodeWithText` / `assertTextEquals` instead of adding a `contentDescription`. During a string tween, semantics keep the previous label until final layout.

## Upgrade older code

- 0.4 → 0.5: add `Presets` and `Styles` to exhaustive `when` expressions over `MorphAutoSize`.
- 0.3 → 0.4: migrate content-description tests and positional modifier callbacks as above. Recheck positional `MorphOptions` calls and destructuring.
- 0.2: move state writes to call arguments. Replace `numbers = false` with `plugins = listOf(groups(), fade())`, or `listOf(fade())` to drop run scaling too. Add `scale(from = 0.5f)` for the old `scale = true`. Replace cached `isReducedMotion` with `rememberReducedMotion()`.

In `torph-core`, replace `segmentText` with `segmentMorph(text, locale)` and `diffSegments` with `diffMorph(old, newText, locale)`. Pass the target string and carry `result.segments` into the next diff. Both calls default to `NumbersCutter`; pass `plugins = emptyList()` to both for plain text. Read `result.persist` entries via `old` and `new`. IDs are opaque strings; drop `firstId` and `nextId`. See [migration notes](https://github.com/c5inco/torph-compose/blob/main/BREAKING_CHANGES.md).
