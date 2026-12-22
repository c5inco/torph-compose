# Breaking changes

## Unreleased

`TextMorph` and `Modifier.textMorph` now honor `TextStyle.textAlign` across the host's full minimum width. Text may move in fixed-width or `fillMaxWidth()` layouts, including right-to-left paragraphs with start alignment. Remove manual offsets that compensated for the old placement. A label that wraps its content needs no adjustment.

## 0.5.0

See the [changelog](CHANGELOG.md) for highlights and [installation](README.md#install) for Maven coordinates.

### Exhaustive `when` over `MorphAutoSize`

- `MorphAutoSize` adds `MorphAutoSize.Presets` and `MorphAutoSize.Styles` alongside `MorphAutoSize.StepBased`. This is JVM binary-compatible with `0.4.0`, but source-breaking if consumer Kotlin code switches exhaustively over `MorphAutoSize` without an `else` branch. Add branches for `MorphAutoSize.Presets` and `MorphAutoSize.Styles` (or an `else` branch).

## 0.4.0

See the [changelog](CHANGELOG.md) for highlights and [installation](README.md#install) for Maven coordinates.

**Recompile consumers against matching `0.4.0` builds of all Torph modules.** `0.4.0` adds parameters to `TextMorph`, `Modifier.textMorph`, and `MorphOptions` and switches semantics from `contentDescription` to `SemanticsProperties.Text`.

### Semantics and text-layout signatures

- `TextMorph` previously set `contentDescription`; both `TextMorph` and `Modifier.textMorph` now expose `SemanticsProperties.Text` and `SemanticsActions.GetTextLayoutResult` instead, matching `BasicText`. During a tween, the previous label and its matching layout remain until the final frame is laid out. Replace `assertContentDescriptionEquals(...)` / `onNodeWithContentDescription(...)` on morphing labels with `assertTextEquals(...)` / `onNodeWithText(...)` unless the caller explicitly attaches its own `contentDescription`, and remove duplicate text or `contentDescription` semantics on `Modifier.textMorph` hosts.
- `MorphOptions` adds `softWrap`, `maxLines`, `minLines`, `overflow`, and `autoSize` (validated in `init`: `minLines >= 1`, `maxLines >= 1`, `minLines <= maxLines`). Revisit positional `MorphOptions` constructor calls and destructuring.
- `Modifier.textMorph` inserts `color: ColorProducer? = null` and `onTextLayout: ((TextLayoutResult) -> Unit)? = null` before `onAnimationStart` / `onAnimationComplete` / `onAnimationCancel`. Use named arguments when passing callbacks.

## 0.3.0

See the [changelog](CHANGELOG.md) for highlights and [installation](README.md#install) for local Maven coordinates. The preview below refers to [PR #9](https://github.com/c5inco/torph-compose/pull/9).

**Recompile consumers against matching builds of all Torph modules.** `0.3.0` removes overloads and changes types. There is one word-first renderer. No plugin restores the previous diff, IDs or exact pixels.

| Source revision | Apply these rules |
| --- | --- |
| `v0.2.0` | Compose, state, core and reduced motion. Even an unchanged `TextMorph(title)` now slides digits directly and groups long replacements. |
| PR #9 preview `de834a5` | All sections. Keep existing `standard()` and migrated `segmentMorph` / `diffMorph` calls. Check custom plugins and nullable lists. |

Resolve symbols before editing, including aliases, wrappers, method references and generated `copy` calls. Scope the names below to `des.c5inco.torph.compose`, `.plugins` and `.core`. Convert positional arguments to names **against the source signature first**. Never replace every `scale`, `numbers`, `at` or `duration` by spelling alone.

### Compose: choose the motion you need

Both baselines: remove Boolean `scale` from both `TextMorph` overloads and `numbers` from the string overload. Remove both from `MorphOptions` and `MorphOptions.copy`. Revisit destructuring because component positions changed. Import factories from `des.c5inco.torph.plugins.*` in `torph-compose`.

| Source condition | Target rewrite |
| --- | --- |
| No flags, or only the new default look is needed | Omit `plugins`. The default is `listOf(numbers(), groups(), fade())`. |
| `numbers = false` | Use `plugins = listOf(groups(), fade())` for plain digits. Use `listOf(fade())` if even long runs must not scale. |
| `numbers = true` | Choose `numbers()` for masked slides or `odometer()` for intermediate digits. Include the other desired effects explicitly. Numeric formatting via `value` and `decimals` is independent of this choice. |
| `scale = true` and half-size text transitions matter | Add `scale(from = 0.5f)` alongside `fade()` or `standard()`. `scale()` alone defaults to `0.95f` and decorates text. Keep motion properties such as `from(scale = 0f)`. |
| `scale = false` | Omit the scale decorator. Also omit `groups()` and bundles containing it if the intent is no run scaling. |
| Preview: explicit non-null list plus flags | Keep the list if it already selected plugin motion. Remove ignored flags. Review any `classic()` separately. |
| Preview: `classic()` | Delete the import. For the new defaults omit the sole plugin argument, or use `standard()` as a bundle or extension base. For wheels use the recipe below. Review mixed lists by hand. |
| Preview: `plugins = null` or nullable list | Omit a literal null on a defaulted constructor or composable. Use `custom ?: listOf(numbers(), groups(), fade())` for dynamic defaults or to reset `copy`. Omitting `copy`'s argument keeps the old value. Preserve explicit `emptyList()`. |

Before (`v0.2.0` or preview), with two runtime switches:

```kotlin
TextMorph(text = title, scale = grow, numbers = roll)
```

After, choosing rolling digits and individual text fades:

```kotlin
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.plugins.*

TextMorph(text = title, plugins = buildList {
    add(if (roll) odometer() else fade())
    if (grow) add(scale(from = 0.5f))
})
```

`odometer()` already fades plain text individually. Use `listOf(odometer(), groups())` to scale replacements of six or more boxes together. For rolling digits and a letter-by-letter wave, use `listOf(odometer(), wave())`. Reversing that order lets `wave()` claim figures first through `standard()`.

**Order is behavior.** A list replaces the defaults. An empty list still matches words and moves persistent segments. Unhandled arrivals appear and departures disappear immediately. Use `disabled = true` to snap everything.

- The first non-null `tween` supplies the sequence. The first non-null `whole` cut takes the string. Otherwise the first word claim wins. Put `odometer()` before `standard()` if wheels should own the figure, including symbols.
- `prepare` runs in list order before motion hooks. The first non-null `classify` result selects a kind. Only the **last** `kind` declaration for that name owns it. `animate` and `text` need no ownership. `standard()` bundles the default effects and owns text, unlike three separate entries.
- The first claiming run handles a replacement before individual hooks. The first matching primary hook wins unless it calls `pass()`. Matching decorations accumulate in list order, specific kind before wildcard within one plugin. Keep options stable with `remember` or a `morphPlugin` key covering all captured options.

### State: move writes to the call site

Both baselines: keep `rememberTextMorphState()` for read-only inspection. Only `isAnimating` is observable. `layoutResult`, `liveCount` and `segments` (now `List<MorphSegment>`) are snapshots. Replace **reads as well as writes** of `text`, `style`, `options` and callbacks with application-owned inputs. For ordinary labels pass them to `TextMorph` with `state = state`. For a custom host replace the state-only modifier as follows.

Before:

```kotlin
val state = rememberTextMorphState()
state.text = title
state.style = style
state.options = options
state.onAnimationStart = started
state.onAnimationComplete = completed
state.onAnimationCancel = cancelled
Spacer(Modifier.textMorph(state))
```

After, with the same `String`, `TextStyle`, `MorphOptions` and `() -> Unit` inputs:

```kotlin
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.Modifier
import des.c5inco.torph.compose.*

val state = rememberTextMorphState()
Spacer(Modifier.textMorph(
    state = state,
    text = title,
    style = style,
    options = options,
    onAnimationStart = started,
    onAnimationComplete = completed,
    onAnimationCancel = cancelled,
))
```

Attach each state to one node at a time. Detaching cancels active motion using the latest cancellation callback. The first layout after attachment displays the target without animating.

`TextMorph` and `MorphOptions` accept `ease: MorphEase?`. An explicit ease wins, then the first non-null plugin ease, then `MorphEase.Curve()`. Omit the ease or pass `null` to inherit. Pass `MorphEase.Curve()` to force the default curve. Review code reading `options.ease` as non-null. Springs settle by motion rather than a fixed duration.

### Core: migrate the whole diff loop

Both baselines: use `des.c5inco.torph.core.*`. The preview already offered the new API alongside the removed one.

| Removed symbol or usage | Target and conditions |
| --- | --- |
| `segmentText`, `SimpleSegmenter` | `segmentMorph`, `MorphSegmenter` (default). Keep a custom `Segmenter` if needed. Boundaries can change. Drop `firstId`. |
| `diffSegments(old, newText, …)` | `diffMorph(old, newText, …)`. Pass the previous result's `segments`. Drop `nextId`. |
| `diffSegments(old, new, …)` with two lists | No list-to-list overload. Supply the original target string and cutters. Joining pre-cut parts can lose boundaries, identity or transformations. |
| `SegmentOptions` | Move `cursorIndex` to `diffMorph`. Core defaults to `listOf(NumbersCutter)`; use `plugins = emptyList()` on **both** calls to disable numeric cutting. `segmentation` and `maxSegments` are Compose options, not core arguments. Review custom cutting needs manually. |
| `Segment`, `SegmentKind` | `MorphSegment` with opaque `String` ID and nullable string `kind`. Check `isNewline` separately. In Compose use `MorphKinds.DIGIT` and `MorphKinds.SYMBOL` (formerly `NUMBER_SYMBOL`). Plain text can have null kind. Allow custom kinds. No direct `place`, `group` or `roll` fields. |
| `DiffResult`, `persist` pairs | `MorphDiffResult`, `PersistedSegment.old` / `.new` instead of `.first` / `.second`. `was` gives the prior text when changed. Handle `splits`, `replaces` and `replacedBy` if tracking boxes. `isEmpty` now also checks splits, text and offsets. |
| `findNumericWords`, `NumericWord`, `places` | No equivalent span/places API. Inspect `segmentMorph` results. `isNumericWord` tests one candidate, not a paragraph. |
| `needsWordSegmentation` | No public predicate replacement. Let matching handle shaping, or choose `Segmentation.WORD` in Compose when whole words are required. |
| Preview: `segmentNumber`, `NumbersCutter.DIGIT`, `NumbersCutter.SYMBOL` | Use `segmentMorph(value, locale)` and `diffMorph` for subsequent edits. Core numeric kinds are `"digit"` and `"symbol"`. Review custom ID allocation or forced cuts manually. |
| Preview: `decimalSeparator(locale)`, `hasDigit`, `numericSkeleton` | Use `NumberSymbols.forLocale(locale).decimalSeparator.toString()` for a string separator. For a Unicode digit test use `value.codePoints().anyMatch { Character.isDigit(it) }`. There is no public skeleton helper. |

Before:

```kotlin
val old = segmentText("USD 19", locale)
val change: DiffResult = diffSegments(old, "USD 20", locale)
val next = diffSegments(change.segments, "USD 21", locale, nextId = change.nextId)
```

After (`locale` is `java.util.Locale`):

```kotlin
import des.c5inco.torph.core.*

val old = segmentMorph("USD 19", locale)
val change: MorphDiffResult = diffMorph(old, "USD 20", locale)
val next = diffMorph(change.segments, "USD 21", locale)
check(next.text == "USD 21")
```

Do not parse IDs as numbers. Use `result.text` for offsets when a `whole` cutter transforms input. `NumberSymbols`, `formatNumber`, `Segmenter` and `Segmentation` remain public.

### Preview only: update plugin receivers, time and locale

`@MorphDsl` hides implicit outer receivers. Move `letters` to `MorphPluginBuilder`, hooks to `text` or `kind`, and `delay` or `pass()` to the motion hook. Keep property assignments in `from`, `to` or `at`. Those blocks and `MorphKeyframes` can read `MotionTrackInfo` such as `delta`, `em` and `segment`. Use `MotionTrackInfo` for helpers that only read track data.

Before (`de834a5`):

```kotlin
val lift = morphPlugin("lift") {
    linger = 1.5f
    text {
        letters = true
        enter { from { delay = stagger(0.04f); offsetY = -em } }
    }
    tween { _, target, ctx -> listOf(TweenFrame(target, atMs = ctx.durationMs)) }
}
val marks = redline(linger = 1.5f)
```

After:

```kotlin
import des.c5inco.torph.compose.morphPlugin
import des.c5inco.torph.core.TweenFrame
import des.c5inco.torph.plugins.redline

val lift = morphPlugin("lift") {
    lingerFraction = 1.5f
    letters = true
    text {
        enter {
            delay = stagger(0.04f)
            from { offsetY = -em }
        }
    }
    tween { _, target, ctx -> listOf(TweenFrame(target, at = ctx.duration)) }
}
val marks = redline(lingerFraction = 1.5f)
```

- Rename `MorphPlugin.linger`, builder `linger` and `redline(linger = …)` to `lingerFraction`, including overrides. Keep the `Float`: the largest fraction holds deletion space, so `1.5f` means 600 ms at 400 ms. `redline()` lives in `torph-plugins`.
- Replace `TweenContext(durationMs = ms)` with `TweenContext(duration = ms.milliseconds, locale = locale)` and `TweenFrame(value, atMs = ms)` with `TweenFrame(value, at = ms.milliseconds)`. Import `kotlin.time.Duration.Companion.milliseconds`. Forward existing `Duration` values directly. Frame times are finite, nonnegative, nondecreasing offsets from the change. End with the target string. Return `null` to let the next tween try. Keep `at(0.5f)` keyframe fractions unchanged.
- Use `TweenContext.locale` and `MorphPrepareContext.locale` instead of assuming US punctuation. Both use `java.util.Locale`, as do `MorphOptions` and core. `TextMorph` takes Compose `Locale`, e.g. `androidx.compose.ui.text.intl.Locale("de-DE")`. `countup()` and `trend()` expect one amount; `mask(MaskSide.Auto)` compares the first. `countup()` preserves target precision, grouping and affixes and declines malformed grouping.

### Both baselines: check accessibility and live reduced motion

In `0.3.0`, `TextMorph` set `contentDescription` to the laid-out label after `whole` transforms (superseded in `0.4.0` by `SemanticsProperties.Text` and `GetTextLayoutResult` on both `TextMorph` and `Modifier.textMorph`). During a tween, the previous label remains until the final frame is laid out. Review overrides that still describe the raw input.

Keep `TextMorph`'s default `respectReducedMotion = true`. On Android, `isReducedMotion(context)` is a snapshot. Replace cached reads such as `remember { isReducedMotion(context) }` with `rememberReducedMotion()` in composition. For a custom modifier pass `options.copy(snap = options.snap || reduced)` using that observed value. Android watches animator scale while mounted. Linux/X11 follows the toolkit setting when available; macOS and Windows report `false`.

### Consumer checks

- [ ] Compile all consumers against one checkout. Check imports, overloads, options copies, state writes, callback forwarding and any dependencies compiled against removed signatures.
- [ ] Compare omitted plugins, an empty list and wheels on `19 → 20 → 18`. Interrupt before settling. Check that cancellation replaces completion for the superseded morph and the final value settles.
- [ ] Check joined text, ranges and retained IDs after a word split and a caret edit. Include a joined emoji and a shaping-sensitive word.
- [ ] Try `1.234,50 €` with German and `١٬٢٣٤٫٥٠` with Egyptian Arabic. Check direction, precision, final frame and deletion hold. Test explicit and inherited easing on both entry points.
- [ ] On a mounted Android label change animator scale from nonzero to zero mid-morph. Expect immediate settlement. Restore a nonzero scale and verify only future edits animate. Compare `respectReducedMotion = false` and `disabled = true`.
