# Changelog

## Unreleased

- Fixed a 64 ms copy of the old text that showed text already removed by `discard()` or by a slotted exit with no hook, such as figures discarded from `1,234` to `234`.
- The handoff from the whole paragraph, and the crossfade of a split word, now last no longer than a spring's settle time, as they already did for a curve's duration.
- Documented that spring keyframes run longer than spring moves, that only an animator scale of 0 changes motion, digits-only `flap()` drums, and font variation axes among the layout properties not to change every frame.

## 0.5.1

- Fixed `TextStyle.textAlign` in `TextMorph` and `Modifier.textMorph` when the host is wider than the text. If you used manual offsets to compensate, see the [migration note](BREAKING_CHANGES.md#051).
- Kept moving text, `redline()` holds and accessibility bounds aligned when the host resizes mid-morph.
- Clarified that `typewriter()` retains matched text, including shared suffixes. Its behavior is unchanged.
- Updated the Gallery Composer to place plugins by role, explain placement and keep timing controls in sync.

## 0.5.0

See [installation](README.md#install) and [migration notes](BREAKING_CHANGES.md).

### Breaking changes

- Adding `MorphAutoSize.Presets` and `MorphAutoSize.Styles` to the sealed `MorphAutoSize` interface is JVM binary-compatible with `0.4.0`, but source-breaking for downstream exhaustive `when (autoSize)` expressions without an `else` branch.

### Added

- `MorphAutoSize.Presets(sizes)` selects the largest fitting size from a non-empty list of finite positive `sp` values (normalized to ascending unique order), sharing `StepBased`'s binary search and baseline-anchored smooth scaling.
- `MorphAutoSize.Styles(styles)` scans a priority-ordered list of `TextStyle` candidates (preferred first, fallback last) and merges each over the caller's base `TextStyle`, allowing `lineHeight`, `letterSpacing`, `fontWeight`, and `fontSize` (unspecified or finite positive `sp`) to step down together on design-system type scales such as Material 3.
- `@Immutable` annotations on `MorphAutoSize` and its implementations (`StepBased`, `Presets`, `Styles`).
- Gallery `Type scale` featured tile and Composer `Step` / `Presets` / `Styles` auto-size mode controls with editable preset chips, type-scale ladder presets, max-height slider, and Kotlin snippet generation.

### Changed and fixed

- Explicit `TextMorph(color = ...)` keeps precedence over `MorphAutoSize.Styles` step colors and brushes across measurement, toggling back to `Color.Unspecified`, and `onTextLayout`, while preserving outgoing segment colors when `color` changes mid-morph and keeping dynamic `ColorProducer` updates draw-phase only.
- `TextStyle.background` highlight blocks now fade smoothly during the 64 ms handoff and across fading segments and rolling odometer rows instead of staying opaque and popping away.
- `redline()` linger holds now compare layout-affecting geometry only (keeping linger active across paint-only color or brush edits) and ignore older unrelated exits.
- Tightened mixed-style morph rendering: preserves per-segment paints, backgrounds, and shadows on outgoing segments when styles diverge, applies `style.alpha` consistently across segment and rolling odometer draws, refreshes rejected `Styles` candidates after async font loads, and keeps `em`-sized base fonts aligned in bleed and linger calculations.

## 0.4.0

See [installation](README.md#install) and [migration notes](BREAKING_CHANGES.md#040).

### Breaking changes

- `TextMorph` and `Modifier.textMorph` now expose `SemanticsProperties.Text` and `SemanticsActions.GetTextLayoutResult` instead of `contentDescription`, matching `BasicText`. Update UI tests from `assertContentDescriptionEquals` / `onNodeWithContentDescription` to `assertTextEquals` / `onNodeWithText`, and remove duplicate `contentDescription` semantics on `Modifier.textMorph` hosts.
- `MorphOptions` adds `softWrap`, `maxLines`, `minLines`, `overflow`, and `autoSize`; `Modifier.textMorph` inserts `color: ColorProducer?` and `onTextLayout` before the animation callbacks (use named arguments).

### Added

- `MorphAutoSize.StepBased` fits text to the available space and smoothly scales matching segments around their baselines during a morph, independently of plugin transforms and `MorphSizeMode`.
- `BasicText` parity features on `TextMorph`, `Modifier.textMorph`, and `MorphOptions`: `FirstBaseline` / `LastBaseline` alignment lines (`Modifier.alignByBaseline()`), `SemanticsProperties.Text` and `GetTextLayoutResult`, `onTextLayout`, draw-phase `ColorProducer` overloads, and `softWrap`, `maxLines`, `minLines`, and `overflow` (`Clip`, `Ellipsis`, `Visible`).
- Gallery and Composer updates: auto-size balance preset, editable auto-size bounds/step controls, labeled playback controls, animated Gallery navigation, and an adaptive Android launcher icon.
- `ColorProducer` + `blur()` macrobenchmarks and a regenerated Android Baseline Profile.

### Changed and fixed

- `TextStyle.brush` gradients now span the full paragraph continuously both at rest and during multi-line morphs (unless `style.shadow`, `style.background`, or a custom segment painter is active).
- Width, height, style, and line/overflow changes reflow pending plugin tweens without restarting their clock. Transitions involving a truncated endpoint (`maxLines`, ellipsis, or non-`Visible` overflow) snap cleanly and resume morphing when text fits.

## 0.3.0

See [installation](README.md#install) and [migration from v0.2.0 or the PR #9 preview](BREAKING_CHANGES.md#030).

### Breaking changes

- One word-first renderer replaces the old diff and motion flags. Digits now slide directly by default. Use `odometer()` for intermediate digits. An explicit plugin list replaces the defaults.
- Pass inputs and callbacks to `TextMorph` or `Modifier.textMorph`, not `TextMorphState`. Core callers now use `segmentMorph` and `diffMorph` with opaque string IDs.

### Added

- Build effects with `morphPlugin` in `torph-compose`, or add `torph-plugins` for the catalogue. Try and combine effects in the shared Android and Desktop Gallery and copy Kotlin from Composer.

### Changed and fixed

- `TextMorph` follows live reduced-motion settings where available and exposes the final rendered label to accessibility services, not intermediate tween values.
- Numeric effects use the configured locale. Width and style changes can reflow a tween without restarting its clock.
- Mixed-direction text placement is more accurate. Shared layout caches and deferred preparation reduce initial work for eligible labels, moving some work to the first edit.
