# Changelog

## 0.4.0

See [installation](README.md#install) and [migration notes](BREAKING_CHANGES.md).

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
