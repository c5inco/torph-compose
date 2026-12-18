# Benchmarks

How Torph for Jetpack Compose is profiled on Android, how the allocation guard works, and how to reproduce measurements on a physical device.

## Drawing and hot path (`0.3.0`)

- **No per-frame composition:** Animation state lives in plain float channels driven by one frame loop and read only in layout and draw.
- **Deferred short-label first layout:** Eligible single-line labels (up to 64 UTF-16 code units) measure and draw the full paragraph once on initial display and defer segment preparation until the first text change, reusing shaped paragraph regions on update (see [RENDERING.md](RENDERING.md)).
- **Shared layout cache:** `rememberTextMorphState()` shares a bounded 256-entry `TextMeasurer` within the same view environment, reducing duplicate measurements across sibling labels.
- **Layer isolation and fixed slots:** Drawing runs in its own graphics layer so sibling redraws (clocks, progress indicators, ripples) do not re-record text (`RedrawIsolationTest`). Setting `sizeMode = MorphSizeMode.Snap` skips the per-frame bounds layout pass for fixed-size counters.
- **Plugin cost:** Plain text and default `numbers()` reuse cached paragraph slices and layouts across animation frames. Wheels (`odometer()`), custom painters (`dissolve()`, `shatter()`, `glitch()`, `neon()`), blur (`blur()`, `smoke()`), and multi-step tweens (`countup()`) do additional layout or draw work and should be profiled on target hardware.

## Allocation guard

`DrawAllocationTest` in `:torph-compose` measures process-wide ART allocations per animated frame across 600 frames (~200 live segments) for both the default plugins and `odometer()`, failing above **16 KB per frame**, and separately checks `simultaneousWordSplits`. It guards against per-segment lambdas, string building, or other allocations creeping into the draw path.

Measured process-wide allocation per frame in `DrawAllocationTest` (three runs per phone):

| phone | Compose 1.10 (`0.1.0`) | Compose 1.12 (`0.2.0`+) |
| --- | ---: | ---: |
| Pixel 10 Pro | 4.4–4.9 KB | 11.7–14.4 KB |
| Pixel 7 | 3.3–3.8 KB | 11.7–12.3 KB |
| Pixel 4 XL | 3.0 KB | 11.2 KB |

Compose 1.12 allocates a ~40-byte lambda inside every `drawText` of a `TextLayoutResult` (`AndroidParagraph.paint`), adding ~8 KB/frame across ~205 segments that Torph's draw code does not cause. That lambda is gone in Compose 1.13 alphas (returning allocation to 3–5 KB/frame). **To do:** lower the ceiling back to 12 KB once Torph builds against Compose 1.13 or later (see the `TODO` in `DrawAllocationTest`).

## Running the suite

`:benchmark` is a Macrobenchmark module targeting `:demo`'s `benchmark` build (R8-minified, with `:torph-compose`'s Baseline Profile):

```bash
./gradlew :benchmark:connectedBenchmarkAndroidTest
```

| class | benchmarks |
| --- | --- |
| `PerfScreenBenchmark` | `morph50`, `morph200`, `morph1000`, `morph1000Edit` (`AUTO`), `morph50Grapheme`, `morph200Grapheme` (`GRAPHEME`), `startup` |
| `FeatureBenchmark` | `numberRolling`, `numberIncrement`, `interruption`, `multiLine`, `colorProducerPlain`, `colorProducerBlurStatic`, `colorProducerBlur` |
| `ColdChangeBenchmark` | `firstChangesAfterColdStart` |
| `FirstLayoutBenchmark` | Cold and warm first-layout and first-update comparisons across plain `Text`, eager morph, deferred morph, repeated labels, and bidi (`warmPlain8`, `warmMorph8Auto`, `warmMorph8AutoLazy`, `firstUpdate8AutoLazy`, `warmBidi8Auto`, etc.) |

The benchmark variant installs as `des.c5inco.torph.demo.benchmark`, so it coexists with the debug demo. `BenchmarkDeviceState` temporarily fixes the highest supported refresh rate and enables animations during runs, then restores and verifies the device's original settings. Results (JSON and Perfetto traces) land in `benchmark/build/outputs/connected_android_test_additional_output/`; frame timing is under `sampledMetrics`. Traces open in [ui.perfetto.dev](https://ui.perfetto.dev) or Android Studio.

For per-phase text-change timings (`measure`, `segment`, `diff`, `place`, `setup`), the demo's Perf and Numbers screens enable `TextMorphDiagnostics.logTimings`:

```bash
adb logcat -s TextMorphPerf
```

### Baseline Profile

`:torph-compose` ships a generated Baseline Profile (`torph-compose/src/androidMain/generated/baselineProfiles/baseline-prof.txt`, bundled in the AAR as `baseline-prof.txt`) covering `des.c5inco.torph.compose.**`, `des.c5inco.torph.core.**`, `BuiltInKt`, and `OdometerTrend`. To regenerate it with one phone attached (without a work profile):

```bash
./gradlew :torph-compose:generateBaselineProfile
```

Regenerate after major changes to the hot path or AGP upgrades (AGP 9 names `internal` members after the module rather than the variant). Keep animations enabled while generating so the profile records the animated path rather than snaps.

## Running on a physical device

Common gotchas on a personal phone:

- **Animations must be on.** With `animator_duration_scale` at `0`, `TextMorph` respects reduced motion and snaps every change. Set `adb shell settings put global animator_duration_scale 1` before running and restore afterwards if needed (`BenchmarkDeviceState` handles this automatically inside the Macrobenchmark harness).
- **Play Protect can block the install.** Sideloading the test APK can trigger `INSTALL_FAILED_VERIFICATION_FAILURE` or an on-device prompt. Approve once or turn off *Verify apps over ADB* in Developer options. On Android 13 and earlier, answer *Don't send* if Play Protect prompts during compilation resets.
- **A leftover trace processor stalls runs.** Macrobenchmark uses `/data/local/tmp/trace_processor_shell` on port `9001`. An orphaned process from an interrupted run stalls later runs; check with `adb shell ps -A | grep trace_processor` and stop stale instances before starting.
- **Another UiAutomation owner breaks every test** with `UiAutomation not connected` (Layout Inspector, accessibility automation tools, or a stale instrumentation session). Check with `adb shell dumpsys activity | grep -A2 "Active instrumentation"`.
- **A copy in a work profile blocks installation** with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`. Build with `./gradlew :demo:assembleBenchmark :benchmark:assembleBenchmark`, install both APKs with `adb install --user 0 -r -t`, and run with `am instrument --user 0`.

Keep the screen awake and unlocked for the entire run. To rerun without reinstalling, invoke instrumentation directly using an app-owned output directory:

```bash
adb shell am instrument -w -r \
  -e additionalTestOutputDir /sdcard/Android/media/des.c5inco.torph.benchmark/bench-out \
  -e class des.c5inco.torph.benchmark.PerfScreenBenchmark \
  des.c5inco.torph.benchmark/androidx.test.runner.AndroidJUnitRunner
```

## Historical baseline snapshot (`0.2.0`)

> **Snapshot, not a `0.3.0` spec.** These three-phone numbers were measured in October 2026 on `0.2.0` (AGP 9.4, Kotlin 2.4, Compose 1.12), before deferred first-layout preparation, bidi selection-geometry acceleration, and the `0.3.0` plugin pipeline. Frame times also vary by several milliseconds between runs depending on which CPU core the scheduler picks (touch-triggered changes get a CPU boost; timer-driven changes often run on middle or slow cores). Rerun `:benchmark` before relying on exact numbers for `0.3.0`.

Measured with `CompilationMode.Partial()`, three warm iterations per benchmark, against the R8-minified `benchmark` build:

| phone | Android | display | frame budget |
| --- | --- | --- | ---: |
| Pixel 10 Pro | 17 | 120 Hz | 8.3 ms |
| Pixel 7 | 17 | 90 Hz | 11.1 ms |
| Pixel 4 XL | 13 | 90 Hz | 11.1 ms |

Text morphing (median text-change cost; Frame CPU P50 / P99 and P99 overrun, where negative overrun means early):

| benchmark | segments | Pixel 10 Pro | Pixel 7 | Pixel 4 XL |
| --- | ---: | --- | --- | --- |
| `morph50` (`AUTO`) | 19 | 1.6 ms \| 4.1 / 12.0 ms (-1.5) | 2.6 ms \| 4.5 / 15.1 ms (+4.9) | 3.3 ms \| 7.5 / 19.6 ms (+3.6) |
| `morph50Grapheme` | 50 | 2.1 ms \| 4.8 / 12.7 ms (-1.0) | 2.9 ms \| 5.5 / 17.1 ms (+7.1) | 3.4 ms \| 8.2 / 19.7 ms (+4.4) |
| `morph200` (`AUTO`) | 67 | 3.6 ms \| 6.1 / 13.7 ms (-0.4) | 5.2 ms \| 5.8 / 18.3 ms (+8.0) | 7.5 ms \| 16.5 / 25.6 ms (+12.9) |
| `morph200Grapheme` | 200 | 3.7 ms \| 7.4 / 16.6 ms (+3.1) | 5.6 ms \| 7.0 / 20.4 ms (+8.1) | 9.1 ms \| 12.3 / 29.0 ms (+16.7) |
| `morph1000` | 340 | 8.8 ms \| 9.6 / 23.9 ms (+12.9) | 12.1 ms \| 11.6 / 33.2 ms (+21.2) | 25.8 ms \| 15.1 / 57.2 ms (+44.8) |
| `morph1000Edit` | 332 | 7.5 ms \| 6.5 / 18.1 ms (+4.6) | 8.8 ms \| 7.4 / 23.7 ms (+13.5) | 12.5 ms \| 15.9 / 41.3 ms (+27.1) |

Numbers, interruption, and reflow (Frame CPU P50 / P99, P99 overrun):

| benchmark | what it drives | Pixel 10 Pro | Pixel 7 | Pixel 4 XL |
| --- | --- | ---: | ---: | ---: |
| `numberRolling` | random jumps, most digits roll | 4.7 / 11.8 ms, -1.3 | 4.7 / 10.1 ms, -0.1 | 5.3 / 7.4 ms, -9.1 |
| `numberIncrement` | +1 taps, one or two digits roll | 4.0 / 7.9 ms, -1.7 | 3.8 / 10.2 ms, -0.4 | 4.2 / 7.2 ms, -11.4 |
| `interruption` | 80 ms timer plus live typing | 5.3 / 10.6 ms, -3.0 | 4.2 / 11.3 ms, -4.0 | 6.9 / 11.3 ms, -5.8 |
| `multiLine` | paragraph swap, lines reflow | 4.2 / 9.9 ms, -4.1 | 4.7 / 10.7 ms, -4.0 | 4.3 / 6.1 ms, -11.5 |

Key takeaways from that baseline that still guide tuning:

- **Numbers, rapid interruption, and multi-line reflow** hold their deadlines at P99 across all three devices.
- **The expensive frame is the text-change frame**, dominated by placement (character box lookup and segment geometry), which is why unchanged leading lines are reused on edits and why `0.3.0` adds deferred preparation and shared layout caching for short labels.
- **CPU core placement matters for timer-driven updates:** tap-triggered edits get an Android CPU boost (running on middle/big cores), whereas periodic timers start on slower cores after idle time.
