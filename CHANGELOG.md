# Changelog

## 0.3.0

See [installation](README.md#install) and [migration from v0.2.0 or the PR #9 preview](BREAKING_CHANGES.md).

### Breaking changes

- One word-first renderer replaces the old diff and motion flags. Digits now slide directly by default. Use `odometer()` for intermediate digits. An explicit plugin list replaces the defaults.
- Pass inputs and callbacks to `TextMorph` or `Modifier.textMorph`, not `TextMorphState`. Core callers now use `segmentMorph` and `diffMorph` with opaque string IDs.
- `TextMorph` now reports `SemanticsProperties.Text` and `SemanticsActions.GetTextLayoutResult` instead of `contentDescription`, matching `BasicText`. Update UI tests from `assertContentDescriptionEquals` / `onNodeWithContentDescription` to `assertTextEquals` / `onNodeWithText`.

### Added

- `MorphAutoSize.StepBased` fits text to the available space and smoothly scales matching segments during a morph, independently of plugin transforms and `MorphSizeMode`.
- Build effects with `morphPlugin` in `torph-compose`, or add `torph-plugins` for the catalogue. Try and combine effects in the shared Android and Desktop Gallery and copy Kotlin from Composer.
- Added `BasicText` parity features to `TextMorph`, `Modifier.textMorph`, and `MorphOptions`: `FirstBaseline` / `LastBaseline` alignment lines (`Modifier.alignByBaseline()`), `SemanticsProperties.Text` and `GetTextLayoutResult`, `onTextLayout`, draw-phase `ColorProducer` overloads, and `softWrap`, `maxLines`, `minLines`, and `overflow` (`Clip`, `Ellipsis`, `Visible`).

### Changed and fixed

- `TextMorph` follows live reduced-motion settings where available and exposes the final rendered label to accessibility services, not intermediate tween values.
- Numeric effects use the configured locale. Width, height, style, and line/overflow changes can reflow a pending plugin tween without restarting its clock. Transitions involving a truncated endpoint (`maxLines`, ellipsis, or non-`Visible` overflow) snap cleanly and resume morphing when text fits.
- `TextStyle.brush` gradients now span the full paragraph continuously both at rest and during multi-line morphs (unless `style.shadow`, `style.background`, or a custom segment painter is active).
- Mixed-direction text placement is more accurate. Shared layout caches and deferred preparation reduce initial work for eligible labels, moving some work to the first edit.
