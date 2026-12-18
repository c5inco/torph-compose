# Status

Current implementation status for Torph for Jetpack Compose `0.4.0`.

## Implemented

- **Core engine (`:torph-core`):** Pure Kotlin/JVM word-first segmentation (`segmentMorph`), diffing (`diffMorph`), place-value number cutting (`NumbersCutter`), locale-aware formatting (`formatNumber`, `NumberSymbols`), spring math, and opaque string segment IDs.
- **Compose library (`:torph-compose`):** Kotlin Multiplatform library targeting Android (`minSdk` 24+) and Compose for Desktop (JVM 17+). Provides `TextMorph` (`String` and `Number` overloads, with `Color` and draw-phase `ColorProducer` variants), `Modifier.textMorph`, read-only `TextMorphState`, `FirstBaseline`/`LastBaseline` alignment lines, `SemanticsProperties.Text` and `GetTextLayoutResult`, `onTextLayout`, `softWrap`/`maxLines`/`minLines`/`overflow` (`Clip`, `Ellipsis`, `Visible`), `MorphAutoSize` (`StepBased` in `0.4.0`; `Presets` and `Styles` unreleased on `main`) smooth auto-sizing, continuous paragraph-space `TextStyle.brush` morphing, easing curves and live springs, `MorphClip`, live reduced-motion observation, the `morphPlugin` DSL, and 6 built-in plugins (`standard`, `numbers`, `odometer`, `groups`, `fade`, `scale`).
- **Plugin catalogue (`:torph-plugins`):** Kotlin Multiplatform library (Android + Desktop) with 26 optional plugins covering numbers, matching, masks, physical motion, glyph cycling, and ink effects.
- **Rendering optimizations:** Shared bounded `TextMeasurer` pool across views/environments, bidi selection geometry with resolved run directions, and bounded deferred first-layout preparation with shaped paragraph-region reuse for eligible short labels (see [RENDERING.md](RENDERING.md)).
- **Demo apps (`:demo`, `:desktop-demo`):** Shared interactive plugin Gallery and live Composer across Android and Desktop, plus Android playground, examples, and diagnostic screens.
- **Verification and profiling:** Unit, Desktop UI, ABI, and Android instrumentation test suites, including the `MorphParityHarness` differential suite, `TypographyReferenceTest`, `DrawAllocationTest`, Macrobenchmarks, and a generated Android Baseline Profile (see [REGRESSION_TESTING.md](REGRESSION_TESTING.md), [TYPOGRAPHY_REFERENCE.md](TYPOGRAPHY_REFERENCE.md), and [BENCHMARKS.md](BENCHMARKS.md)).
- **Publishing:** `maven-publish` is configured for all three libraries: tagged releases publish prebuilt KMP artifacts to the GitHub Pages Maven repository (`https://c5inco.github.io/torph-compose/maven`), alongside `./gradlew publishLocal` and Gradle composite builds (`includeBuild`).

## Not yet set up

- **Maven Central publishing:** Signing, credentials, and automated release publishing are not configured yet.
- **Cross-run screenshot goldens:** Roborazzi or similar snapshot goldens are not set up; Android pixel verification uses live same-device comparisons in `MorphParityHarness` and `TypographyReferenceTest`.

## Out of scope

- `AnnotatedString` mixed-span styling
- Text selection
- Glyph-level (`drawGlyphs`) path morphing
