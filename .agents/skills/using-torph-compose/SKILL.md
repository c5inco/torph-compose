---
name: using-torph-compose
description: "Implements and customizes morphing text animations in Jetpack Compose and Compose Multiplatform with torph-compose and torph-plugins 0.5.0. Use when adding TextMorph, Modifier.textMorph, MorphAutoSize smooth auto-sizing (StepBased, Presets, Styles), ColorProducer draw-phase colors, BasicText layout/overflow/semantics parity, built-in or catalogue plugins (odometer, wave, mask, slot, countup, redline, etc.), MorphEase springs or curves, custom morphPlugin hooks, or migrating from torph-compose 0.2.0, 0.3.0, or 0.4.0. Not for plain static Compose Text or upstream web/JS torph."
license: MIT
---

# Using Torph for Jetpack Compose (0.5.0)

Adds morphing text transitions to Jetpack Compose (Android `minSdk` 24+, `compileSdk` 37+) and Compose for Desktop (JVM 17+) using `des.c5inco.torph:torph-compose` and optional `des.c5inco.torph:torph-plugins`.

## Critical 0.5.0 rules (avoid these common mistakes)

- Do not pass `scale: Boolean` or `numbers: Boolean` to `TextMorph` or `MorphOptions`; those 0.2.0 flags were removed. Use `plugins = listOf(...)` instead.
- Do not write to `TextMorphState` (`state.text = ...`, `state.style = ...`, `state.options = ...`). `TextMorphState` is read-only (`isAnimating` is observable; `segments`, `layoutResult`, `liveCount` are snapshots). Pass inputs and callbacks to `TextMorph` or `Modifier.textMorph`, and attach each state to only one node at a time (`check(!attached)`).
- Passing an explicit `plugins` list replaces the defaults (`listOf(numbers(), groups(), fade())`); it does not append to them. Pass `emptyList()` for word-first matching with no motion hooks.
- Default `numbers()` slides digits directly behind a soft mask. Use `plugins = listOf(odometer())` for rolling intermediate digits.
- Both built-in plugins (`:torph-compose`, 6 plugins) and catalogue plugins (`:torph-plugins`, 26 plugins) live in package `des.c5inco.torph.plugins`.
- `TextMorph` takes `androidx.compose.ui.text.intl.Locale` (default `Locale.current`). `MorphOptions` (default `java.util.Locale.getDefault()`), `MorphPrepareContext`, `TweenContext`, and `:torph-core` take `java.util.Locale`.
- Core types (`Segmentation`, `MorphSegment`, `TweenFrame`, `TweenContext`, `segmentMorph`, `diffMorph`) live in `des.c5inco.torph.core`, not `des.c5inco.torph.compose`.
- Both `TextMorph` and `Modifier.textMorph` expose `SemanticsProperties.Text` and `SemanticsActions.GetTextLayoutResult` (not `contentDescription`). Use `assertTextEquals` / `onNodeWithText` in UI tests, and do not add redundant `Modifier.semantics { contentDescription = ... }` around `Modifier.textMorph`.
- On `Modifier.textMorph`, `color: ColorProducer? = null` and `onTextLayout: ((TextLayoutResult) -> Unit)? = null` appear before `onAnimationStart`/`onAnimationComplete`/`onAnimationCancel`; always pass callbacks by name.
- `MorphAutoSize.StepBased` and `MorphAutoSize.Presets` require finite positive `sp` values (`0 < minFontSize <= maxFontSize`, `stepSize >= 0.0001.sp`; `Presets` requires a non-empty list, normalized to ascending unique order) and override `style.fontSize`. `MorphAutoSize.Styles` takes a non-empty priority-ordered `List<TextStyle>` (preferred first, fallback last) merged over the base style (`base.merge(step)`); each candidate's `fontSize` must be unspecified or finite positive `sp` (not `em`), and explicit `TextMorph(color = ...)` or `ColorProducer` keeps precedence over step colors/brushes. `MorphOptions` requires `1 <= minLines <= maxLines`.
- Include all captured parameters in `morphPlugin(..., key = ...)` or `remember` plugins that capture state (such as `mask(from = { ... })` or `rows { ... }`), otherwise recomposition creates an unequal plugin instance.
- `tween { from, to, ctx -> ... }` in `morphPlugin` returns a `List<TweenFrame>?` of multi-step string sequences (like `countup()`), not easing curves. Use `MorphEase.Curve` or `MorphEase.Spring` for animation easing.

## Dependencies

`0.5.0` is published via a GitHub Pages Maven repository (not on Maven Central yet). Consumer floors: Android `minSdk` 24 / `compileSdk` 37, or JVM 17 for Compose for Desktop.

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
    implementation("des.c5inco.torph:torph-compose:0.5.0") // core + TextMorph + morphPlugin + 6 built-ins
    implementation("des.c5inco.torph:torph-plugins:0.5.0") // optional 26-plugin catalogue
}
```

Use `des.c5inco.torph:torph-core:0.5.0` only when you need pure Kotlin/JVM `segmentMorph` and `diffMorph` without Compose.

## Basic usage

Pass a changing `String` or `Number` to `TextMorph`:

```kotlin
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.unit.sp
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.plugins.odometer

@Composable
fun PriceDisplay(price: Double, status: String) {
    // Default plugins: listOf(numbers(), groups(), fade())
    TextMorph(text = status, style = TextStyle(fontSize = 20.sp))

    // Numeric overload formats with locale grouping and half-up rounding;
    // NaN and infinities (Double or Float, with or without decimals) show the
    // locale's symbols, such as "NaN", "∞" and "-∞" in English
    TextMorph(
        value = price,
        decimals = 2,
        locale = Locale("en-US"),
        style = TextStyle(fontSize = 32.sp),
        plugins = listOf(odometer()),
    )
}
```

For `text: String`, Torph does not reformat the string; pass an `androidx.compose.ui.text.intl.Locale` matching its separators and digits (for example `Locale("de-DE")` for `"1.234,50 €"` or `Locale("ar-EG")` for `"١٬٢٣٤٫٥٠"`). Note that `odometer()` does not claim NaN or infinity symbols because they have no digits, so they morph as plain text.

## Choosing and stacking plugins

Plugins evaluate left to right:

- Put `odometer()` **before** a text effect (`listOf(odometer(), wave())`) so the wheel claims figures while the text effect animates prose words. Do not assume all number-category plugins behave like `odometer()`: `countup()` supplies a string-sequence `tween`, `trend()` decorates on top of `standard()`, and `reveal()` claims every word by position (including prose).
- Pair structural matchers with a motion plugin: `listOf(words(), slot())` swaps every changed word whole (including numbers), whereas `listOf(slot(), words())` lets `slot()`'s `NumbersCutter` cut numbers by place while `words()` swaps prose words whole. Pair `tokens()` with `standard()` (`listOf(tokens(), standard())`).
- Add `scale(from = 0.95f)` alongside `standard()` or `fade()` to combine scaling with default motion.
- Use `listOf(groups(), fade())` to treat digits as plain text (no vertical digit slide), or `listOf(fade())` to also disable 6+-box run scaling.

Read `reference/catalogue.md` when choosing or configuring any of the 6 built-in or 26 catalogue plugins (exact signatures, defaults, enums, and `@RequiresApi(31)` / platform caveats).

## Easing and springs

`TextMorph` resolves `ease: MorphEase?` in order: explicit `ease` parameter, first non-null `MorphPlugin.ease` in the plugin list, then `MorphEase.Curve()` (`MorphEasings.Default`, ease-out-expo). A plugin's `ease` is a **morph-wide** default when the caller sets none (later plugins' `ease` is ignored).

```kotlin
import des.c5inco.torph.compose.*
import kotlin.time.Duration.Companion.milliseconds

// Curve preset or parsed CSS cubic-bezier()
TextMorph(text = title, ease = MorphEase.Curve(MorphEasings.EaseOutBack), duration = 600.milliseconds)
TextMorph(text = title, ease = MorphEase.Curve(cssCubicBezier("cubic-bezier(0.19, 1, 0.22, 1)")))

// Live velocity-preserving physical spring (TextMorph duration is ignored)
TextMorph(text = title, ease = MorphEase.Spring(stiffness = 100f, damping = 10f, mass = 1f))
```

Inside a custom plugin, you can set `MorphEase.Spring` or `MorphEase.Curve` at three levels:

1. `ease = MorphEase.Spring(...)` on `morphPlugin` (morph-wide default when `TextMorph` passes `ease = null`; defaults to `base?.ease` when extending; `duration` in hooks reflects the spring's settle duration).
2. `trackEase = MorphEase.Spring(...)` inside `enter`, `persist`, or `exit` (default for tracks in that phase).
3. `ease = MorphEase.Spring(...)` directly on `from(...)`, `to(...)`, `slide(...)`, or `keyframes(...)`.

**Live spring vs timed spring:** Any track with an explicit `duration` parameter or hook `trackDuration` converts an active `MorphEase.Spring` (whether set on that track, `trackEase`, or inherited from the morph) into a sampled `FloatTweenSpec` over that whole-millisecond duration instead of running a live spring (and an underdamped spring can overshoot properties like `alpha` unless you pass a curve ease such as `MorphEase.Curve(MorphEasings.EaseOut)` for that track). Leave both track `duration` and `trackDuration` unset to keep live velocity-preserving spring physics.

## Authoring a custom plugin

Extend `standard()` so you keep default digit motion and exits. When setting `letters = true`, opt out of `standard()`'s inherited `GroupsPlugin.runs` (which otherwise captures contiguous replacements of 6+ letters and bypasses your `text { enter }` hook):

```kotlin
import androidx.compose.runtime.Composable
import des.c5inco.torph.compose.MorphEase
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.compose.morphPlugin
import des.c5inco.torph.plugins.standard

@Composable
fun BouncyLabel(text: String, lift: Float = 0.3f) {
    val plugin = morphPlugin("bouncy-arrival", extends = standard(), key = lift) {
        ease = MorphEase.Spring(stiffness = 280f, damping = 18f)
        letters = true
        runs { claim { _, _ -> true }; enter(null); exit(null) }
        text {
            enter {
                delay = stagger(0.04f)
                from(alpha = 0f, offsetY = em * lift)
            }
        }
    }
    TextMorph(text = text, plugins = listOf(plugin))
}
```

Read `reference/custom-plugins.md` when authoring custom plugins using `keyframes`, `SlotInk` movers, `classify`, `runs`, `draw` painters, `tween` sequences, wheel extensions (`odometer()`), or hook priority rules.

## Text layout, auto-sizing, and draw-phase color

`TextMorph` and `Modifier.textMorph` match key `BasicText` capabilities:

- **Smooth auto-sizing (`MorphAutoSize`):** Fits the rendered text (after plugin transforms) to the parent's bounds and smoothly scales matching segments around their baselines while exits keep their old size and arrivals use the target size. Choose one of three `@Immutable` strategies:
  - `MorphAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 112.sp, stepSize = 0.25.sp)`: binary-searches continuous `sp` steps, overriding `style.fontSize`.
  - `MorphAutoSize.Presets(sizes: List<TextUnit>)`: binary-searches discrete finite positive `sp` sizes (normalized to ascending unique order), overriding `style.fontSize`.
  - `MorphAutoSize.Styles(styles: List<TextStyle>)`: linearly scans priority-ordered candidate styles (preferred first, fallback last), merging each over the base style (`base.merge(step)`) so `lineHeight`, `letterSpacing`, and `fontWeight` step down together (ideal for Material 3 type scales where a fixed `lineHeight` would clip or gap). Each candidate's `fontSize` must be unspecified or finite positive `sp`; explicit `TextMorph(color = ...)` and `ColorProducer` keep precedence over step colors/brushes.
  ```kotlin
  // StepBased
  TextMorph(
      text = balance,
      modifier = Modifier.width(220.dp),
      maxLines = 1,
      autoSize = MorphAutoSize.StepBased(minFontSize = 16.sp, maxFontSize = 64.sp, stepSize = 1.sp),
  )

  // Discrete sizes
  TextMorph(
      text = balance,
      modifier = Modifier.width(220.dp),
      maxLines = 1,
      autoSize = MorphAutoSize.Presets(listOf(16.sp, 24.sp, 32.sp, 48.sp)),
  )

  // Material 3 typography ladder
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
  `minLines` reserves vertical space without shrinking text to fill empty lines; if the smallest size or last style still overflows, `overflow` applies. `sizeMode = MorphSizeMode.Snap` snaps only container bounds. Constraint-only changes refit immediately, and `onTextLayout` reports only the selected paragraph (never search probes or intermediate scales). On `Modifier.textMorph`, pass `MorphOptions(autoSize = ...)`.
- **Wrapping, overflow, baselines, and `onTextLayout`:** Pass `softWrap: Boolean = true`, `maxLines: Int = Int.MAX_VALUE`, `minLines: Int = 1`, `overflow: TextOverflow = TextOverflow.Clip` (`Clip`, `Ellipsis`, `Visible`), and `onTextLayout: ((TextLayoutResult) -> Unit)? = null`. Both `TextMorph` and `Modifier.textMorph` emit `FirstBaseline` and `LastBaseline` alignment lines (`Modifier.alignByBaseline()`). Transitions with a truncated endpoint (`maxLines`, ellipsis, or non-`Visible` overflow) snap cleanly and resume morphing once text fits; `TextOverflow.Visible` keeps morphing past bounds.
- **Draw-phase `ColorProducer` and paragraph-space `TextStyle.brush`:** Both `String` and `Number` `TextMorph` overloads (and `Modifier.textMorph`) accept `color: ColorProducer` so color animations redraw without recomposing or relayout (returning `Color.Unspecified` falls back to the selected style's color or brush, including a merged `MorphAutoSize.Styles` rung). `TextStyle.brush` gradients span the full paragraph continuously at rest and during multi-line morphs when all active segments share the same brush and alpha and no `style.shadow`, `style.background`, or custom segment painter is active.

## Clipping, accessibility, reduced motion, and custom containers

- **Digit clipping:** `MorphClip.Default` (`overflow = 0.25f`, `inset = 0.1f`) clips rolling strips with 25% overflow / 10% inset and uses measured glyph ink + `0.15em` fade for `SlotInk.Figures`/`SlotInk.Glyphs`. Non-default clips (`MorphClip.lineBox()`, `MorphClip.window()`, or custom `MorphClip(...)`) override both rolling strips and soft slot measurement. Keep `inset > -overflow`.
- **Fixed counter slots and long text:** Use `sizeMode = MorphSizeMode.Snap` to skip per-frame bounds layout for fixed-size slots. Use `segmentation = Segmentation.WORD` (`import des.c5inco.torph.core.Segmentation`) for long paragraphs.
- **Accessibility and reduced motion:** Both `TextMorph` and `Modifier.textMorph` expose `SemanticsProperties.Text` and `SemanticsActions.GetTextLayoutResult` for the final laid-out text (after `whole` transforms; during a tween such as `countup()`, the previous label and layout remain until the final frame is laid out). Override with `Modifier.clearAndSetSemantics`. `TextMorph` observes reduced motion live (`rememberReducedMotion()`); on Desktop, Linux/X11 reads toolkit animation settings where available, while macOS, Windows, and headless JVMs report `false`.
- **Custom containers (`Modifier.textMorph`):** Semantics and baseline alignment lines are built into `Modifier.textMorph`. Wire reduced-motion snapping explicitly via `MorphOptions(snap = rememberReducedMotion())`, pass `color: ColorProducer?` / `onTextLayout` / animation callbacks by name, and attach each remembered state to only one node at a time:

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
    Spacer(
        Modifier.textMorph(
            state = state,
            text = title,
            style = style,
            options = options,
        ),
    )
}
```

## Migrating from 0.2.0, 0.3.0, or 0.4.0

See the full migration guide in [BREAKING_CHANGES.md](https://github.com/c5inco/torph-compose/blob/main/BREAKING_CHANGES.md).

- **From 0.4.0 to 0.5.0:** `MorphAutoSize` adds `Presets` and `Styles` (JVM binary-compatible, source-breaking for exhaustive `when (autoSize)` without an `else` branch). Add branches for `MorphAutoSize.Presets` and `MorphAutoSize.Styles` (or an `else` branch).
- **From 0.3.0 to 0.4.0:** Replace UI test assertions using `assertContentDescriptionEquals(...)` / `onNodeWithContentDescription(...)` on morphing labels with `assertTextEquals(...)` / `onNodeWithText(...)` (matching `BasicText`), remove duplicate `contentDescription` semantics on `Modifier.textMorph` hosts, use named arguments on `Modifier.textMorph` (`color: ColorProducer?` and `onTextLayout` precede animation callbacks), and revisit positional `MorphOptions` calls/destructuring (`softWrap`, `maxLines`, `minLines`, `overflow`, and `autoSize` were added).
- **From 0.2.0:** Remove `scale` and `numbers` booleans from `TextMorph` and `MorphOptions` (revisit `MorphOptions` positional arguments/destructuring). Note that passing `numbers()` alone drops plain-text fades and run scaling, and omitting `scale()` does not stop `groups()` scaling; map `numbers = false` to `listOf(groups(), fade())` (or `listOf(fade())` for no run scaling), `numbers = true` to `standard()` or `odometer()` plus desired text effects, and `scale = true` to adding `scale(from = 0.5f)`.
- Move all reads and writes of `text`, `style`, `options`, and callbacks off `TextMorphState` onto `TextMorph` or `Modifier.textMorph`.
- In `:torph-core`, replace `segmentText`/`SimpleSegmenter`/`diffSegments`/`Segment`/`DiffResult` with `segmentMorph`/`MorphSegmenter`/`diffMorph`/`MorphSegment`/`MorphDiffResult` (opaque `String` IDs, `PersistedSegment.old`/`.new`; core numeric kinds are plain strings `"digit"` and `"symbol"`, while `MorphKinds.DIGIT`/`MorphKinds.SYMBOL` live in `des.c5inco.torph.compose` only; drop `firstId`/`nextId` and pass the target string rather than two pre-cut lists).
- Replace cached `remember { isReducedMotion(context) }` with live `rememberReducedMotion()`.
