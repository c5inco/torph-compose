# Contributing

Thanks for taking a look. This is a small personal project, so please open an
issue before starting anything large.

## Building

```bash
./gradlew :torph-core:test           # pure-Kotlin tests, no device or Android SDK needed
./gradlew :torph-compose:desktopTest # headless Compose UI tests on Desktop JVM
./gradlew :torph-plugins:desktopTest # catalogue plugin tests on Desktop JVM
./gradlew :desktop-demo:test         # shared Gallery and Composer tests on Desktop JVM
./gradlew :demo:installDebug         # the demo app
./gradlew publishLocal               # the three libraries into ~/.m2, to try them in another project
```

The full task list, the prerequisites, and the ways to consume a source build are in the README
([Modules and building from source](README.md#modules-and-building-from-source) and
[Install](README.md#install)).

`:torph-compose` has instrumentation tests that need a running emulator or a
connected device:

```bash
./gradlew :torph-compose:connectedDebugAndroidTest
```

On macOS arm64, apksim 1.1.17205650 can crash in ART's `MoveToExceptionHandler`
when `steadyStateDrawAllocatesLittle` follows `simultaneousWordSplits`. Reversing
the two tests can also crash. Run the full suite with `DrawAllocationTest` last,
after `WheelAllocationTest`. With the test APK installed in the named instance:

```bash
pkg=des.c5inco.torph.compose
classes=$(find torph-compose/src/androidDeviceTest -name '*Test.kt' ! -name DrawAllocationTest.kt \
  -exec basename {} .kt \; | LC_ALL=C sort | sed "s/^/$pkg./" | paste -sd, -)
ANDROID_CLI_APKSIM=1 android apksim -- am --instance torph instrument --headless -w -r \
  -e class "$classes,$pkg.DrawAllocationTest" \
  des.c5inco.torph.compose.test/androidx.test.runner.AndroidJUnitRunner
```

For the default discovery order, set `DROIDSIM_VM_OPTIONS=-Xusejit:false`
on the `android apksim` command and omit `-e class` and its argument.

Benchmarks live in `:benchmark`. See [docs/BENCHMARKS.md](docs/BENCHMARKS.md),
including the notes on running against a physical device.

## Code style

- `kotlin.code.style=official`.
- The library modules use Kotlin's `explicitApi()` mode, so every public
  declaration needs an explicit visibility modifier and return type, plus KDoc
  explaining what it is for.
- Keep animation state reads out of composition. They belong in the layout or
  draw phase. `DrawAllocationTest` will fail if the draw path starts
  allocating per frame.

## Behavior changes

This library is a port, and part of its value is that it behaves like torph
and feels familiar to anyone who knows it. If a change alters observable
behavior, say in the pull request how it lines up with upstream torph. Deliberate divergence is fine, but it should
be a decision rather than a side effect.

## Tests

- Logic changes in `:torph-core` need unit tests. The diff has property-style
  tests over random strings; extend them rather than adding one-off cases where
  that fits.
- Rendering changes should come with a note on what you verified on a device,
  since not everything is covered by automated tests.
