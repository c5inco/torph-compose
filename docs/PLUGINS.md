# Plugin authoring

How to build custom plugins with `morphPlugin` in `:torph-compose`, and how the engine resolves hooks, priority, wheels, classifiers, slots, and errors.

## Example

Lift arriving letters into place while keeping default digit motion, exits, and grouped runs (needs only `:torph-compose`):

```kotlin
import androidx.compose.runtime.Composable
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.compose.morphPlugin
import des.c5inco.torph.plugins.standard

@Composable
fun CartLabel(count: Int, lift: Float = 0.3f) {
    val arrival = morphPlugin("cart-arrival", extends = standard(), key = lift) {
        letters = true
        text {
            enter {
                delay = stagger(0.04f)
                from(alpha = 0f, offsetY = em * lift)
            }
        }
    }
    val label = if (count == 1) "1 item" else "$count items"
    TextMorph(text = label, plugins = listOf(arrival))
}
```

- `letters = true` requests individual letters where shaping allows.
- `extends = standard()` inherits default digit motion, exits, and grouped runs so `text { enter { ... } }` overrides only plain-text arrival.
- `em` converts em units to pixels.
- Include every captured parameter in `key` (or `remember` the plugin with those inputs) so equal configurations compare equal across recompositions.

## Matching and exits

Try the built-in matcher before writing a `whole` cutter. With `letters = true`, SILENT → LISTEN keeps all six IDs: the letters slide rather than exit and re-enter. Check `diff.persist`, `diff.enter` and `diff.exit` in `prepare` before replacing that behavior.

If you need custom identities, cut the **rendered string** at grapheme and shaping boundaries. Use `des.c5inco.torph.core.pluginCutRanges(value, ctx.locale)` inside `whole { value, ctx -> … }`, not a loop over Kotlin `Char`s. A single visible unit can span several code units, and even separate graphemes may need to shape together. Reuse IDs from `ctx.previous` for matches; `ctx.id()` always makes a fresh one. An invalid cut silently defers to the next cutter or the word-first diff.

The **incoming** plugin list handles exits too. If a warning should leave differently from a normal label, selecting a plugin by the new label loses that distinction. Read the previous label in `prepare` and use the result in `exit`:

```kotlin
val status = morphPlugin("status") {
    prepare { it.fromText == "Warning" }
    text {
        enter { from(alpha = 0f) }
        exit { to(alpha = 0f, offsetY = if (state == true) -em else em) }
    }
}
```

## Layout and ink during a morph

- Change layout properties such as `letterSpacing` or a font variation axis (for example width) once alongside the new text. Updating them every frame can snap the layout and cancel the morph. For a changing tint, use a draw-time `ColorProducer` instead.
- Use `draw` for transient ink, such as a flash on arrival. Torph clears the painter when `effect` settles at zero. Set the resting appearance with `TextMorph`'s `style` or `color`.
- If a phrase is expensive to paint per letter, try `segmentation = Segmentation.WORD`. It can reduce the number of boxes at the cost of individual letter motion. Compare frame times with the same phrases and effect before switching; fewer boxes don't always improve performance.

## DSL receivers

`@MorphDsl` restricts each block to its own receiver:

- Set `ease`, `letters`, `lingerFraction`, `fold`, `maxShift`, `prepare`, `tween`, `whole`, `claim`, `segment`, `token`, `affinity`, `touches`, `classify`, `runs`, `text`, `animate(kind)`, `kind(name)`, and `decorate(kind)` on `MorphPluginBuilder`.
- Register `enter`, `persist`, and `exit` inside `text`, `animate`, or `kind(...)`.
- Set `delay`, `trackEase`, `trackDuration`, `removeOnFade`, or call `pass()` inside the phase hook (`enter`, `persist`, `exit`).
- Endpoints (`from`, `to`) and `keyframes` can still read `MotionTrackInfo` (`delta`, `em`, `segment`, etc.), for example `from { offsetX = delta.x; offsetY = -em }` and `keyframes { at(0f) { scale = 0.5f } }`. Calling `pass()` inside `from` is a compile error; call it directly in `enter` instead.

## Easing and springs

Custom plugins can animate tracks with both curves (`MorphEase.Curve`) and real physical springs (`MorphEase.Spring`). You can set `MorphEase` at three levels:

- **Morph-wide default (`ease` on `morphPlugin`):** Used for the whole morph when `TextMorph` does not pass an explicit `ease` (the first plugin in the list with a non-null `ease` wins; when extending a plugin, `ease` defaults to `base?.ease`). `wave()` sets an underdamped spring this way:
  ```kotlin
  val bouncy = morphPlugin("bouncy", extends = standard()) {
      ease = MorphEase.Spring(stiffness = 320f, damping = 14f)
      // ...
  }
  ```
  Under a `MorphEase.Spring`, `duration` inside motion hooks reports the spring's computed settle duration, so relative delays and durations like `stagger(0.12f)` or `duration * 0.4` scale automatically. (`TweenContext.duration` still reflects the caller's configured `duration`.)
- **Per-phase default (`trackEase` inside `enter`, `persist`, or `exit`):** Applies to every track declared in that hook unless the track sets its own `ease`.
- **Per-track override:** Pass `ease = MorphEase.Spring(...)` or `MorphEase.Curve(...)` directly to `from(...)`, `to(...)`, `slide(...)`, or `keyframes(...)`.

**Live spring vs timed spring:** A `MorphEase.Spring` runs as a live `FloatSpringSpec` (preserving velocity on interruption) only when neither track `duration` nor hook `trackDuration` is set. Setting an explicit track `duration` or `trackDuration` samples any active `MorphEase.Spring` (whether set on that track or inherited from the morph) into a whole-millisecond `FloatTweenSpec`; pass an explicit curve ease such as `MorphEase.Curve(MorphEasings.EaseOut)` if you want a timed fade without spring overshoot.

**Live springs in keyframes run longer on short moves:** A live spring on a position from `from`, `to` or `slide` stops within half a pixel of rest. `keyframes` stop within 0.001 of their progress instead, whatever the distance, so on a move shorter than about 500 px the same spring runs longer and draws more frames for motion that looks the same. For example, a 7 dp drop under a critically damped spring ran about twice as long. Use `from` for a move to rest, or give `keyframes` a `duration` to run the spring over a fixed time.

## Plugin order and hook priority

Passing `plugins` replaces the defaults (`listOf(numbers(), groups(), fade())`); passing `emptyList()` keeps word-first matching with no motion hooks. Plugins evaluate left to right:

- **String-sequence `tween` and `prepare`:** `tween { from, to, ctx -> ... }` returns a `List<TweenFrame>?` defining a multi-step **string sequence** (such as `countup()`), not a property easing curve; the first plugin returning a non-null list claims the sequence (an empty or invalid non-null list blocks later providers and falls back to a direct morph). For each morph, all plugins run `prepare` in list order before motion hooks. Both contexts expose the configured `java.util.Locale`. `TweenContext.duration` and `TweenFrame.at` are Kotlin `Duration` values starting at the change; the last frame's value must match the target.
- **Cutters and run claims:** The first valid non-null `whole` cut claims the full string (invalid `whole` cuts are rejected so a later plugin can still win); otherwise the first plugin to claim a word cuts it. The first run claim handles a contiguous replacement before individual segment hooks run; a winning run claim with no hook for a phase (such as `enter(null)`) hands that phase back to individual hooks without trying later run plugins. When extending `standard()` with `letters = true`, add `runs { claim { _, _ -> true }; enter(null); exit(null) }` so `GroupsPlugin.runs` does not capture 6+-letter replacements ahead of your `text` hooks.
- **Primary motion hooks and kind ownership:** For a segment, the first matching motion hook wins unless it calls `pass()` (calling `pass()` inside a primary `animate` hook skips that plugin's owned-kind hook too). If several plugins declare `kind` for the same name, only the **last** plugin owns that kind. `animate` (including `text`) requires no ownership.
- **Decorators and linger:** Matching `decorate` hooks accumulate in list order, specific kind before wildcard within each plugin. The largest `lingerFraction` determines how long removed text holds layout space (`1.5f` means 1.5× the morph duration).
- **Unhandled exits:** A leaving segment handled by no primary exit hook disappears immediately, before decorations run.

## Figures and wheels

- `numbers()` slides digits down from above and symbols up from below with a soft fade. `standard()` bundles `numbers()`, `groups()`, and `fade()` and owns plain text.
- `mask()` and `slot()` keep default digit motion while sliding words through soft and hard windows respectively.
- When stacking `odometer()` with `standard()` or another text effect (such as `wave()`), put `odometer()` first so wheels claim figures (including symbols) while the text effect animates words.
- **Mid-roll script changes:** Switching digit scripts mid-roll keeps the wheel position and updates the destination glyph immediately (for example, a partially visible `6` becomes `٦` without a crossfade or extra turn); a subsequent edit continues from the visible rows even if it reverses direction.
- **Extending wheels:** Wheel digits use `MorphKinds.WHEEL_UP` and `MorphKinds.WHEEL_DOWN` (not `MorphKinds.DIGIT`), and `MotionTrackScope.strip` stays `internal`. To customize a wheel's `enter` or `persist` hook without losing the roll, delegate to the base wheel hook first (and do the same for `MorphKinds.WHEEL_DOWN`):
  ```kotlin
  val base = odometer().kinds.getValue(MorphKinds.WHEEL_UP)
  val pop = morphPlugin("pop-wheel", extends = odometer()) {
      kind(MorphKinds.WHEEL_UP) {
          enter { base.enter?.invoke(this); from(scale = 0.5f) }
          persist { base.persist?.invoke(this); from(scale = 1.2f) }
      }
  }
  ```
  With the base call, the roll is kept and the extra properties apply; overriding wheel `enter` or `persist` without delegating drops starting a new roll. Pass the same `OdometerTrend` to `base` as to `extends = odometer(...)` (and include any captured inputs in `key` inside composables). A later `from(...)` call wins for the properties it declares, so an override can re-declare the base's fade, while `draw`/`effect` does not paint over an active rolling strip. Overriding `text`, wheel `exit`, or adding `decorate(MorphKinds.WHEEL_UP)` / `decorate(MorphKinds.WHEEL_DOWN)` keeps the roll intact automatically.
- **Capturing lambdas:** Remember plugins whose lambdas capture state, such as `remember(flag) { mask(from = { ... }) }`; a fresh lambda instance creates an unequal plugin and restarts or alters behavior across recompositions.

## Classifiers

Use `classify` inside `morphPlugin` to route existing segments to `kind(...)` hooks without changing segmentation or matching:

```kotlin
val badge = morphPlugin("badge", extends = standard()) {
    classify { if (it.text == "NEW") "badge" else null }
    kind("badge") {
        enter { from(alpha = 0f, scale = 0.8f) }
    }
}
```

Keep classifiers pure. The first non-null kind wins for that morph. A classified segment with no matching hooks appears on enter, slides on persist, and disappears on exit.

## Slots and movers

Set `slot` on `kind(...)`, `animate(...)`, or `text` and animate `moverX` / `moverY` (for example `from(moverY = lineClear)`) to move ink independently inside a clipped window:

- `slot = null` (default) leaves the box unclipped.
- `SlotInk.Figures` measures figure glyphs; `SlotInk.Glyphs("Åÿ")` measures custom glyphs; `SlotInk.Hard` clips directly at the cell edges (which can clip italic overhang or accents during motion, matching web `slot()`).
- `slotted` reports whether the resolved kind for the selected hook has a slot.
- Declaring mover tracks (including in keyframes) throws when unslotted in a `text { ... }` hook, a primary `kind(...)` hook, an unowned `animate(kind)` hook, or any `runs` hook. When another plugin owns `kind`, non-text `animate(kind)` uses that owner's slot (silently ignoring mover tracks if the owner has no slot). Decorations cannot set `slot`, may animate movers when the segment's resolved kind is slotted, and silently ignore mover tracks when unslotted.
- On exit, `to` box offsets are relative to the current position, while mover destinations are absolute within the window.
- Set `removeOnFade = true` in a primary exit hook to remove the segment as soon as its alpha reaches zero.

## Error handling

- If a motion hook throws during measurement, `TextMorph` snaps to the target and rethrows the exception.
- If a hook fails during a scheduled tween frame, `TextMorph` logs the exception, cancels the animation, invokes `onAnimationCancel`, and snaps to the goal while keeping active plugins' `whole` transforms (a broken goal cutter can leave the previous display intact).
