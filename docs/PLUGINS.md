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

## DSL receivers

`@MorphDsl` restricts each block to its own receiver:

- Set `letters`, `lingerFraction`, `classify`, `prepare`, `tween`, `whole`, `claim`, `text`, `kind`, and `decorate` on `MorphPluginBuilder`.
- Register `enter`, `persist`, and `exit` inside `text`, `animate`, or `kind(...)`.
- Set `delay`, `removeOnFade`, or call `pass()` inside the phase hook (`enter`, `persist`, `exit`).
- Endpoints (`from`, `to`) and `keyframes` can still read `MotionTrackInfo` (`delta`, `em`, `segment`, etc.), for example `from { offsetX = delta.x; offsetY = -em }` and `keyframes { at(0f) { scale = 0.5f } }`. Calling `pass()` inside `from` is a compile error; call it directly in `enter` instead.

## Plugin order and hook priority

Passing `plugins` replaces the defaults (`listOf(numbers(), groups(), fade())`); passing `emptyList()` keeps word-first matching with no motion hooks. Plugins evaluate left to right:

- **Tweens and `prepare`:** The first plugin returning a non-null `tween` owns the sequence. For each morph, all plugins run `prepare` in list order before motion hooks. Both contexts expose the configured `java.util.Locale`. `TweenContext.duration` and `TweenFrame.at` are Kotlin `Duration` values starting at the change; the last frame's value must match the target.
- **Cutters and run claims:** The first non-null `whole` cutter claims the full string; otherwise the first plugin to claim a word cuts it. The first run claim handles a contiguous replacement before individual segment hooks run.
- **Primary motion hooks and kind ownership:** For a segment, the first matching motion hook wins unless it calls `pass()`. If several plugins declare `kind` for the same name, only the **last** plugin owns that kind. `animate` (including `text`) requires no ownership.
- **Decorators and linger:** Matching `decorate` hooks accumulate in list order, specific kind before wildcard within each plugin. The largest `lingerFraction` determines how long removed text holds layout space (`1.5f` means 1.5× the morph duration).
- **Unhandled exits:** A leaving segment handled by no primary exit hook disappears immediately, before decorations run.

## Figures and wheels

- `numbers()` slides digits down from above and symbols up from below with a soft fade. `standard()` bundles `numbers()`, `groups()`, and `fade()` and owns plain text.
- `mask()` and `slot()` keep default digit motion while sliding words through soft and hard windows respectively.
- When stacking `odometer()` with `standard()` or another text effect (such as `wave()`), put `odometer()` first so wheels claim figures (including symbols) while the text effect animates words.
- **Mid-roll script changes:** Switching digit scripts mid-roll keeps the wheel position and updates the destination glyph immediately (for example, a partially visible `6` becomes `٦` without a crossfade or extra turn); a subsequent edit continues from the visible rows even if it reverses direction.
- **Extending wheels:** Use `morphPlugin("wheel", extends = odometer()) { ... }` rather than Kotlin delegation (`object : MorphPlugin by odometer() {}`), because delegation drops the internal marker used to resolve figure ownership.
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

Set `slot` on a `kind` or on `text` and animate `moverX` / `moverY` (for example `from(moverY = lineClear)`) to move ink independently inside a clipped window:

- `slot = null` (default) leaves the box unclipped.
- `SlotInk.Figures` measures figure glyphs; `SlotInk.Glyphs("Åÿ")` measures custom glyphs; `SlotInk.Hard` clips directly at the cell edges (which can clip italic overhang or accents during motion, matching web `slot()`).
- `slotted` reports whether the resolved kind for the selected hook has a slot.
- Declaring mover tracks in a primary hook (including keyframes) without a slot throws. If another plugin owns the kind without a slot, the engine ignores only the mover tracks; decorations follow the same rule and cannot set `slot`.
- On exit, `to` box offsets are relative to the current position, while mover destinations are absolute within the window.
- Set `removeOnFade = true` in a primary exit hook to remove the segment as soon as its alpha reaches zero.

## Error handling

- If a motion hook throws during measurement, `TextMorph` snaps to the target and rethrows the exception.
- If a hook fails during a scheduled tween frame, `TextMorph` logs the exception, cancels the animation, and displays the final text without plugins until the next edit. Observe cancellations with `onAnimationCancel`.
