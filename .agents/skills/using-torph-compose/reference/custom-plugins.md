# Custom plugin authoring reference (`morphPlugin`)

Complete DSL reference for writing custom `MorphPlugin` instances with `:torph-compose`.

## Contents

- [Builder shape, `extends`, and stability (`key`)](#builder-shape-extends-and-stability-key)
- [DSL receivers (`@MorphDsl`)](#dsl-receivers-morphdsl)
- [Motion properties and `MotionTrackInfo`](#motion-properties-and-motiontrackinfo)
- [Phase hooks, keyframes, and easing](#phase-hooks-keyframes-and-easing)
- [Hook priority and kind ownership](#hook-priority-and-kind-ownership)
- [Slots and movers](#slots-and-movers)
- [Wheels (`odometer`), classifiers, painters, and tweens](#wheels-odometer-classifiers-painters-and-tweens)
- [Error handling](#error-handling)

## Builder shape, `extends`, and stability (`key`)

```kotlin
public fun morphPlugin(
    name: String,
    extends: MorphPlugin? = null,
    key: Any? = null,
    block: MorphPluginBuilder.() -> Unit,
): MorphPlugin
```

- Pass `extends = standard()` to keep default digit motion, exits, and grouped runs while overriding specific phases. Because `standard()` inherits `GroupsPlugin.runs` (capturing contiguous replacements of 6+ boxes), letter-based custom plugins (`letters = true`) should opt out of run grouping with `runs { claim { _, _ -> true }; enter(null); exit(null) }` unless they want 6+-letter replacements scaled as a group.
- Under `extends`, hooks inherited from the base keep reading the base plugin's `prepare` state; new hooks added by your plugin read your `prepare` result (or the base's `prepare` result if you do not declare a new `prepare`).
- Include every captured option in `key` (or wrap creation in `remember(inputs) { ... }`) so equal configurations compare equal across recompositions and do not restart or break morph identity.

## DSL receivers (`@MorphDsl`)

`@MorphDsl` isolates outer receivers:

- On `MorphPluginBuilder`: `ease`, `letters`, `lingerFraction`, `fold`, `maxShift`, `prepare`, `tween`, `whole`, `claim`, `segment`, `token`, `affinity`, `touches`, `classify`, `runs`, `text`, `animate(kind)`, `kind(name)`, `decorate(kind)`.
- Inside `text { ... }`, `animate(kind) { ... }`, `kind(name) { ... }`, `decorate(kind) { ... }`: `slot` (not on `decorate`), `enter { ... }`, `persist { ... }`, `exit { ... }`.
- Inside `enter` / `persist` / `exit` (`MotionTrackScope`): `delay`, `trackEase`, `trackDuration`, `clip`, `removeOnFade`, `origin`, `perspective(...)`, `draw(...)`, `from(...)`, `to(...)`, `keyframes(...)`, `slide(...)`, `discard()`, `pass()`, `stagger(step, cap)`.
- Inside `from { ... }`, `to { ... }`, `at(offset) { ... }` (`MotionProperties`): set property fields and read `MotionTrackInfo` (`delta`, `em`, `segment`, etc.). Calling `pass()` inside `from` is a compile error; call it directly inside `enter` / `persist` / `exit`.
- Never retain `MotionTrackScope` or `MorphKeyframes` beyond their callback, and do not capture the `MotionTrackScope` receiver (for example `state`, `segment`, or `em`) inside a `draw { ... }` lambda; copy needed values into local `val`s before calling `draw`, because the engine reuses one scope instance across hooks.

## Motion properties and `MotionTrackInfo`

`MotionProperties` fields (unset defaults are `Float.NaN`; distances are pixels, angles are degrees):

- **Named-argument OR lambda form** (`from(...)`, `to(...)`, `at(offset, ...)`): `offsetX`, `offsetY`, `alpha`, `scale`, `scaleX`, `scaleY`, `rotation`, `caret` (`0f..1f` text-colored bar 0.06 em wide on right edge), `moverX`, `moverY`.
- **Lambda form ONLY** (`from { ... }`, `to { ... }`, `at(offset) { ... }`): `rotationX`, `rotationY`, `skewX`, `blur` (`@RequiresApi(31)`, half-pixel steps capped at 64 px), `effect` (`0f` at rest, passed as `MorphInk.amount` to `draw`). Calls like `from(blur = 4f)` or `from(effect = 1f)` do not compile.

Read-only `MotionTrackInfo` properties available in hooks, `from`/`to` lambdas, and `keyframes`:

- `phase: MorphPhase` (`ENTER`, `PERSIST`, `EXIT`), `segment: MorphSegment` (`des.c5inco.torph.core.MorphSegment`), `kind: String` (e.g. `MorphKinds.TEXT`, `MorphKinds.DIGIT`, `MorphKinds.SYMBOL`, `MorphKinds.WHEEL_UP`, `MorphKinds.WHEEL_DOWN`), `was: String?` (prior text when persisting).
- `target: Offset`, `currentPosition: Offset`, `cell: Rect`, `delta: Offset` (travel relative to nearest staying neighbor on enter/exit, or `currentPosition - target` on persist; `Offset.Zero` inside a claimed run).
- `index: Int`, `arriving: Int`, `leaving: Int`, `inRun: Boolean`.
- `slotted: Boolean`, `lineClear: Float` (vertical travel in pixels needed to clear a slot including fade margins).
- `duration: Duration` (morph duration, or spring settle duration under `MorphEase.Spring`), `ease: MorphEase`, `state: Any?` (this plugin's `prepare` result), `em: Float`, `TextUnit.toPx(): Float`.

## Phase hooks, keyframes, and easing

- `from(...)` / `from { ... }` applies on `enter` and `persist`: declares where properties start before animating to rest. On `persist`, an offset applies only to an axis at rest. Use the lambda form for `rotationX`, `rotationY`, `skewX`, `blur`, and `effect`.
- `to(...)` / `to { ... }` applies on `exit`: declares where properties end. Box `offsetX`/`offsetY` are relative to the segment's current position; `moverX`/`moverY` destinations are absolute within the slot window. Use the lambda form for `rotationX`, `rotationY`, `skewX`, `blur`, and `effect`.
- `slide(delay, ease, duration)` applies on `persist`: sets timing of a staying segment's slide without adding offset.
- `discard()` applies on `exit`: removes the leaving segment immediately with no decorations.
- `removeOnFade = true` in a primary `exit` hook removes the segment as soon as `alpha` settles at `0f`, even if other tracks remain.
- `keyframes(delay, ease, duration) { at(offset) { ... } }` applies on every phase (use the lambda form `at(offset) { ... }` for `rotationX`, `rotationY`, `skewX`, `blur`, and `effect`). Offsets must be in `0f..1f` in nondecreasing order. On `enter` and `persist`, each property's last declared frame (when at `1f`) must be at rest within `1e-4` or it throws `IllegalArgumentException`: `alpha`, `scale`, `scaleX`, and `scaleY` rest at `1f`, while `offsetX`, `offsetY`, `moverX`, `moverY`, `rotation`, `rotationX`, `rotationY`, `skewX`, `caret`, `blur`, and `effect` rest at `0f`. Exits may end anywhere. Keyframes reset velocity when replacing a moving property and drive progress from `0` to `1`.
- **Live springs vs timed springs:** Setting `MorphEase.Spring` on `morphPlugin.ease` (morph-wide default when `TextMorph` passes `ease = null`; defaults to `base?.ease` when extending), `trackEase`, or a track's `ease` runs a live velocity-preserving `FloatSpringSpec` only when neither track `duration` nor `trackDuration` is set. Passing an explicit track `duration` or `trackDuration` samples any active `MorphEase.Spring` (whether set on that track or inherited from the morph) into a whole-millisecond `FloatTweenSpec`; pass an explicit curve ease (such as `MorphEase.Curve(MorphEasings.EaseOutQuint)` or `MorphEase.Curve(androidx.compose.animation.core.EaseOut)`) if you want a timed fade without spring overshoot.

## Hook priority and kind ownership

1. **String-sequence `tween` and `prepare`:** The first plugin returning a non-null `tween` claims the sequence (an empty or invalid non-null list blocks later tween providers and falls back to a direct morph). All plugins run `prepare(MorphPrepareContext)` in list order before motion hooks.
2. **Cutting:** The first plugin returning a valid non-null `whole` cut owns the full string (invalid `whole` cuts are rejected and a later plugin can still win); otherwise the first plugin whose `claim` matches a word cuts it.
3. **Runs:** The first `runs { claim { ... } }` handles a wholly replaced contiguous run before individual segment hooks run. If the winning run claim has no hook for a phase (for example `enter(null)`), that phase hands back to individual segment hooks without trying later run plugins. (`RunTrackScope` adds `runBounds`, `runRects`, and `runSegments`.)
4. **Primary motion hooks:** The first matching hook wins unless it calls `pass()`. If multiple plugins declare `kind(name)`, only the **last** plugin owns that kind. `animate` and `text` need no ownership; calling `pass()` inside a primary `animate` hook skips that plugin's owned-kind hook as well.
5. **Decorations:** Matching `decorate` hooks run in list order, specific kind before wildcard (`MorphKinds.ANY`) within each plugin. Offsets and rotation add; alpha and scales multiply; the moving hook's timing applies. Keyframed properties do not compose (first track wins).
6. **Linger and unhandled exits:** The largest `lingerFraction` controls how long removed text holds layout space (`1.5f` = 1.5 morph durations). A leaving segment with no primary exit hook disappears immediately before decorations run.

## Slots and movers

Set `slot` on `kind(...)`, `animate(...)`, or `text` to clip contents into a window and animate `moverX`/`moverY` separately from box `offsetX`/`offsetY`:

- `slot = null` (default): unclipped.
- `SlotInk.Figures`: soft-masked figure height (uses measured glyph ink + `0.15em` fade with `MorphClip.Default`, or the explicit `MorphClip` when non-default).
- `SlotInk.Glyphs("Åÿ")`: soft-masked height measured from the given glyph string (same `MorphClip` override rule).
- `SlotInk.Hard`: hard clip at the exact cell edges (no soft fade; can clip italic overhang or accents).
- Declaring `moverX`/`moverY` (including in `keyframes`) throws when unslotted in a `text { ... }` hook, a primary `kind(...)` hook, an unowned `animate(kind)` hook, or any `runs` hook. When another plugin owns `kind`, non-text `animate(kind)` uses that owner's slot (silently ignoring mover tracks if the owner has no slot). Decorations cannot set `slot`, may animate movers when the segment's resolved kind is slotted, and silently ignore mover tracks when unslotted.

## Wheels (`odometer`), classifiers, painters, and tweens

- **Extending `odometer()`:** Wheel digits use `MorphKinds.WHEEL_UP` and `MorphKinds.WHEEL_DOWN` (not `MorphKinds.DIGIT`), and the rolling strip primitive (`MotionTrackScope.strip`) is `internal`. When customizing `odometer()` with `morphPlugin("custom-wheel", extends = odometer())`, override `text`, wheel `exit`, or add `decorate(MorphKinds.WHEEL_UP)` / `decorate(MorphKinds.WHEEL_DOWN)`; overriding wheel `enter` or `persist` disables rolling.
- **Classifiers:** `classify { if (it.text == "NEW") "badge" else null }` routes existing segments to `kind("badge")` without changing matching. Keep classifiers pure; the first non-null result wins.
- **Custom painters:** Call `draw(glyphs = listOf(...), restartEffect = false) { ink -> ... }` inside a hook and animate `effect` (rests at `0f`). Inside `MorphPainter` (`DrawScope.(MorphInk) -> Unit`), read `ink.width`, `ink.height`, `ink.color`, `ink.amount`, and call `ink.content(color, shadow)` or `ink.glyph(index)`. Capture any hook values (`em`, `state`, etc.) into local `val`s before `draw`.
- **String-sequence `tween`:** Import `des.c5inco.torph.core.TweenFrame` (and `TweenContext`). Return a list of `TweenFrame(value, at = Duration)` offsets from the change, or `null` to pass to the next plugin. Frame times must be finite, nonnegative, and nondecreasing, and the last frame must equal `to`. Both `TweenContext` and `MorphPrepareContext` provide `locale: java.util.Locale`; `TweenContext.duration` reflects the caller's configured `duration` even under a `MorphEase.Spring`.

## Error handling

- If a motion hook throws during measurement, `TextMorph` snaps to the target and rethrows.
- If a hook fails during a scheduled tween frame, `TextMorph` logs the exception, cancels the animation, invokes `onAnimationCancel`, and snaps to the goal with `snap = true` while keeping the active plugins' `whole` transforms (a broken goal cutter can leave the previous display intact).
