# Custom plugins (torph-compose)

Import `des.c5inco.torph.compose.*` for the DSL and `des.c5inco.torph.plugins.*` for factories. `morphPlugin(name, extends = null, key = null) { ... }` returns `MorphPlugin`. Include all captured options in `key` or `remember(inputs)` to preserve identity.

Extend `standard()` to keep digit motion and exits. Its grouping intercepts replaced runs of 6+ boxes before letter hooks. To animate individual letters instead:

```kotlin
fun arrival(lift: Float) = morphPlugin("arrival", extends = standard(), key = lift) {
    letters = true
    runs { claim { _, _ -> true }; enter(null); exit(null) }
    text {
        enter {
            delay = stagger(0.04f)
            from(alpha = 0f, offsetY = em * lift)
        }
    }
}
```

## Matching and hook order

For a `whole { value, ctx -> ... }` cut, use `des.c5inco.torph.core.pluginCutRanges(value, ctx.locale)` to keep graphemes and contextually shaped runs intact. Map each range to `MorphSegment(id = ctx.id(), text = value.substring(range))` for fresh identities. To persist a segment, reuse its ID from `ctx.previous` instead. IDs must be distinct and nonempty; text must be nonempty per segment.

- `tween { from, to, ctx -> ... }`: return `null` to defer or a list of `des.c5inco.torph.core.TweenFrame(value, at = duration)` with finite, nonnegative, nondecreasing offsets ending at `to`. An empty or invalid list blocks later providers and morphs directly. `ctx.duration` is the configured duration even under springs.
- First valid `whole` cut wins, otherwise first `claim` per word. Builder options include `segment`, `letters`, `fold`, `maxShift`, `token`, `affinity`, `touches`. Pure `classify { if (it.text == "NEW") "badge" else null }` routes existing segments to `kind("badge")` without changing matching. First non-null classification wins.
- All `prepare { ctx -> ... }` hooks run in order before motion. `MorphPrepareContext` has `fromText`, `toText`, `diff`, `color`, `em`, `ease`, `duration` (spring settle time), `locale` (Java, as in tween). Read its result as `state: Any?`. Inherited hooks retain base state; new hooks use their own preparation or inherit the base's.
- In `runs`, `claim { run, phase -> ... }` takes `List<MorphSegment>` then `MorphPhase.ENTER` or `MorphPhase.EXIT`. First claim wins per replaced run and phase. Missing hooks go straight to individual segments. Run hooks execute per member with shared `runBounds`, `runRects`, `runSegments`.
- First matching primary hook wins. Only the last `kind(name)` owns that kind; `animate(kind)` and `text` (= `animate(MorphKinds.TEXT)`) need no ownership. `pass()` in `animate` also skips that plugin's owned hook.
- `decorate(kind)` runs in plugin order, specific before wildcard `decorate()` within each plugin. Offsets and rotation add, alpha and scales multiply. Moving hook timing wins; first keyframed track wins. No primary exit means immediate removal before decorations. Largest `lingerFraction` reserves gaps in multiples of morph duration.

## Motion DSL

Inside `text`, `kind`, `animate` or `decorate`, set `enter`, `persist` and `exit` hooks. `@MorphDsl` hides outer receivers. Call `pass()` on the phase, not inside a property block.

- `enter` / `persist`: `from(alpha = 0f)` or `from { alpha = 0f }` animates to rest. Persist offsets affect resting axes only; `slide(delay, ease, duration)` changes slide timing.
- `exit`: `to(...)` sets destinations (box offsets relative to current position, movers absolute). `discard()` removes immediately. Primary `removeOnFade = true` removes when alpha settles at zero.
- All phases: `keyframes { at(0f, scale = 0.8f); at(1f) { scale = 1f } }` resets velocity. Offsets must be nondecreasing in 0..1. At 1 on enter/persist, end at rest (within 1e-4): 1 for `alpha`, `scale`, `scaleX`, `scaleY`; 0 for `offsetX/Y`, `moverX/Y`, `rotation`, `rotationX/Y`, `skewX`, `caret`, `blur`, `effect`. Distances use px, angles degrees. `MotionProperties.blur` requires Android API 31 (half-pixel steps to 64 px).
- Track `delay`, `ease`, `duration` override phase `delay`, `trackEase`, `trackDuration`, then morph defaults. A track duration or `trackDuration` turns a live spring into a timed sample that may overshoot. Use a separate `from(alpha = 0f, ease = MorphEase.Curve(MorphEasings.EaseOut), duration = 150.milliseconds)` for a bounded fade.
- Phase controls include `stagger(step, cap)`, `clip`, `origin: TransformOrigin`, `perspective(distance, originZ)`. In hooks and property blocks read `phase`, `segment`, `kind`, `was` (previous text), `index`, `arriving`, `leaving`, `inRun`, `cell`, `target`, `currentPosition`, `em`, `duration`, `ease`, `state`, `TextUnit.toPx()`. `delta` is current minus target on persist, travel relative to the nearest staying neighbor otherwise, zero in claimed runs.

## Slots, wheels and painting

Set `slot` beside the phase hooks, never on `decorate`. Use `SlotInk.Hard` for exact edges, `SlotInk.Figures` or `SlotInk.Glyphs("Åÿ")` for measured ink with 0.15em fade unless overridden by `MorphClip`. Move ink via `moverX/Y`, boxes via `offsetX/Y`. `slotted` reports a slot; `lineClear` is the vertical distance including fade margins. Movers throw in runs or unslotted primary text, kind or unowned animate hooks. Decorations and non-text animate hooks using another plugin's slot silently ignore unslotted movers.

Wheel digits aren't `MorphKinds.DIGIT`. Overriding wheel enter or persist replaces internal strip setup. Delegate first, then override individual properties:

```kotlin
val base = odometer(trend)
val pop = morphPlugin("pop", extends = base, key = trend) {
    for (k in listOf(MorphKinds.WHEEL_UP, MorphKinds.WHEEL_DOWN)) {
        val hooks = base.kinds.getValue(k)
        kind(k) {
            enter { hooks.enter?.invoke(this); from(scale = 0.5f) }
            persist { hooks.persist?.invoke(this); from(scale = 1.2f) }
        }
    }
}
```

Decorations and exit overrides preserve rolls. Painters don't cover active strips. In a phase animate `effect` toward zero and call `draw(glyphs = listOf(...), restartEffect = false) { ink -> ... }`. This is `DrawScope.(MorphInk) -> Unit`: read `ink.width`, `height`, `color`, `amount` (effect); call `ink.content(color, shadow)` or `ink.glyph(index)`. Copy hook values into locals before `draw`; the engine reuses the scope. Never retain track or keyframe receivers.

Measurement failures snap and rethrow. Scheduled tween hook failures log, call `onAnimationCancel` and snap with active `whole` transforms; a broken cutter can leave the previous display intact.
