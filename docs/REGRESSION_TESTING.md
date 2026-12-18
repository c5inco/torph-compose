# Regression testing

How Torph is tested across JVM, Desktop, and Android, and how to extend the Android differential harness (`MorphParityHarness`).

## Test suites

| Module / command | What it covers |
| --- | --- |
| `./gradlew :torph-core:test` | Pure Kotlin/JVM segmentation, place-value number cutting, diffing, spring math, locale formatting, and property-style corpus checks. |
| `./gradlew :torph-compose:desktopTest` | Headless Compose Multiplatform UI, layout, plugin contract, motion pipeline, sequence, slot, clip, and Desktop renderer tests. |
| `./gradlew :torph-plugins:desktopTest` | All 26 catalogue plugins across figures, structure, masks, physical motion, glyph cycling, and ink effects. |
| `./gradlew :desktop-demo:test` | Shared Gallery and live Composer interaction tests (navigation, plugin stacking, parameter tuning, snippet generation). |
| `./gradlew :torph-compose:testAndroidHostTest` | Android API-level guard tests (`GraphicsApiTest`). |
| `./gradlew checkKotlinAbi` | Binary API surface validation against `api/` dump files in `:torph-core`, `:torph-compose`, and `:torph-plugins`. |
| `./gradlew :torph-compose:connectedDebugAndroidTest` | On-device Android instrumentation suite covering differential parity (`MorphRegressionTest`, `MorphFontAndMotionTest`), independent typography (`TypographyReferenceTest`), deferred preparation (`DeferredPreparationTest`, `DeferredFragmentHardwareTest`), bidi geometry (`BidiGeometryTest`, `BidiRangeBoundsTest`), plugin engine & ink (`PluginEngineTest`, `PluginEngineContractTest`, `PluginSequenceTest`, `BlurInkTest`, `InkBleedTest`, `SlotEngineTest`), live reduced motion (`LiveReducedMotionTest`), redraw isolation (`RedrawIsolationTest`), and allocation guards (`DrawAllocationTest`, `WheelAllocationTest`). |

## Android differential harness (`MorphParityHarness`)

`MorphParityHarness` mounts two real `TextMorph` composables on the same manually advanced Compose frame clock. Its default subjects compare the shared bounded `TextMeasurer` against an isolated `TextMeasurer(cacheSize = 0)`, using the same renderer algorithm. Substitute a `MorphSubject` factory to compare another state setup. `MorphScene` and `MorphEnvironment` describe inputs independently of the cache.

### Coverage

| Area | Scenarios and assertions |
| --- | --- |
| Animation | Applied, intermediate, interrupted, and settled frames; digit sliding/rolling, entering/exiting text, scale, and all three `MorphClip` presets. Exact software pixels and selected hardware node captures. |
| Unicode and shaping | 22 cases under `AUTO`, `WORD`, and `GRAPHEME`: kerning pairs, ligatures on/off, composed/decomposed combining marks, Arabic, Hebrew, bidi isolates, Devanagari conjuncts, Thai, CJK/Hangul, skin tones, ZWJ families, flags, keycaps, localized digits, whitespace, tabs, newlines, and long wrapped words. |
| Reproducibility | Seeded sequences (`73013`, `99173`), each with 18 text/style/width/option changes mixing interrupted and completed generations. Every assertion logs seed, step, and input history. |
| Environment | Live density, font scale, layout direction, and font resolver transitions and return to original values; pool separation across owners and default locales (`SharedTextMeasurerTest`). |
| Cache pressure | More than 256 distinct layout inputs and more than 16 strongly held live environment measurers, verifying eviction never breaks live or remounted states. |
| Font loading | Real deferred `AndroidFont` completion at rest, with concurrent edits, and mid-animation. Loading never cancels an active generation, and settled layouts do not retain stale fonts. |
| Accessibility | `disabled = true` and live system `animator_duration_scale = 0` (`LiveReducedMotionTest`), with balanced callbacks and restored device settings in `finally`. |
| Lifecycle | Disposing a moving remembered state cancels once, stops its frame loop, and clears `isAnimating`; remounting produces an independent state. |
| Structural contracts | Target segments reconstruct input text, IDs are unique, channels and bounds are finite, digit strips stay in range, settled exits disappear, callbacks balance, persistent IDs survive, and retargeting preserves current persistent channel values before the next frame. |

### Extending a scenario

Drive both subjects on the same manual clock and check at least one intermediate frame and one settled frame:

```kotlin
val h = MorphParityHarness(rule)
h.mount(MorphScene(text = "Hello world"))
h.update(h.scene.copy(text = "Hello there"))
h.advance(96)
h.check("new-feature-mid", hardware = true)
h.advance(1000)
h.check("new-feature-settled", settled = true, hardware = true)
```

Include a small independent behavioral assertion alongside pixel equality so a vacuous match (such as an animation that never started) cannot pass.

On a pixel mismatch, the harness writes `expected.png`, `actual.png`, `diff.png` (unequal pixels highlighted in magenta), and `replay.txt` into Gradle's `additionalTestOutputDir` (`torph-compose/build/outputs/connected_android_test_additional_output/`), or the target app's external files directory when invoked outside Gradle.

### Running targeted Android suites

```bash
./gradlew :torph-compose:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=des.c5inco.torph.compose.MorphRegressionTest
```

Other focused classes: `MorphFontAndMotionTest`, `DeferredPreparationTest`, `DeferredFragmentHardwareTest`, `BidiGeometryTest`, `BidiRangeBoundsTest`, `TypographyReferenceTest`, `PluginEngineTest`, `DrawAllocationTest`.

### Limits

`MorphParityHarness` is a same-device, same-frame differential check against the segmented renderer itself, not an independent typography oracle. For settled pixel parity against Compose's `BasicText`, see [TYPOGRAPHY_REFERENCE.md](TYPOGRAPHY_REFERENCE.md). For frame-time and allocation profiling, see [BENCHMARKS.md](BENCHMARKS.md).
