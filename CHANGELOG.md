# Changelog

## 0.3.0 alpha (unreleased)

The checkout builds `0.3.0-SNAPSHOT`. See [installation](README.md#use-it-in-your-project) and [migration from v0.2.0 or the PR #9 preview](BREAKING_CHANGES.md).

### Breaking changes

- One word-first renderer replaces the old diff and motion flags. Digits now slide directly by default. Use `odometer()` for intermediate digits. An explicit plugin list replaces the defaults.
- Pass inputs and callbacks to `TextMorph` or `Modifier.textMorph`, not `TextMorphState`. Core callers now use `segmentMorph` and `diffMorph` with opaque string IDs.

### Added

- Build effects with `morphPlugin` in `torph-compose`, or add `torph-plugins` for the catalogue. Try and combine effects in the shared Android and Desktop Gallery and copy Kotlin from Composer.

### Changed and fixed

- `TextMorph` follows live reduced-motion settings where available and exposes the final rendered label to accessibility services, not intermediate tween values.
- Numeric effects use the configured locale. Width and style changes can reflow a tween without restarting its clock.
- Mixed-direction text placement is more accurate. Shared layout caches and deferred preparation reduce initial work for eligible labels, moving some work to the first edit.
