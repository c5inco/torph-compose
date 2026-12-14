package des.c5inco.torph.plugins

import androidx.compose.animation.core.CubicBezierEasing
import des.c5inco.torph.compose.MorphEase
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.MorphPrepareContext
import des.c5inco.torph.compose.MotionTrackScope
import des.c5inco.torph.compose.SlotInk
import des.c5inco.torph.compose.morphPlugin

public enum class MaskSide { Below, Above, Left, Right, Auto }
/** Line counts explicit newline characters, not soft wraps. */
public enum class MaskCascade { Word, Line }

private val Overshoot = MorphEase.Curve(CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f))
private val Clear = MorphEase.Curve(CubicBezierEasing(0.4f, 0f, 0.7f, 0.6f))
private val Figure = Regex("-?[0-9][0-9,]*(?:\\.[0-9]+)?")
private fun figure(text: String) = Figure.find(text)?.value?.replace(",", "")?.toDoubleOrNull() ?: Double.NaN

/**
 * Slide text behind its line. [clear] gives exits a head start, [stagger] spaces arrivals, both
 * as shares of the duration. [MaskSide.Auto] drops text from above when the first figure decreases.
 */
public fun mask(
    from: MaskSide = MaskSide.Below,
    stagger: Float = 0.04f,
    cascade: MaskCascade = MaskCascade.Word,
    letters: Boolean = false,
    bounce: Boolean = false,
    clear: Float = 0.25f,
): MorphPlugin {
    val options = MaskOptions(from, stagger, cascade, letters, bounce, clear)
    return if (options == Defaults) DefaultMask else options.build()
}

/** Choose the arriving edge once per change. Remember the plugin if [from] captures state. */
public fun mask(
    from: (MorphPrepareContext) -> MaskSide,
    stagger: Float = 0.04f,
    cascade: MaskCascade = MaskCascade.Word,
    letters: Boolean = false,
    bounce: Boolean = false,
    clear: Float = 0.25f,
): MorphPlugin = MaskOptions(MaskSide.Auto, stagger, cascade, letters, bounce, clear, from).build()

private val Defaults = MaskOptions(MaskSide.Below, 0.04f, MaskCascade.Word, false, false, 0.25f)
private val DefaultMask by lazy { Defaults.build() }
private class MaskState(val edge: MaskSide, val lines: List<Int>)

private data class MaskOptions(
    val side: MaskSide, val step: Float, val cascade: MaskCascade, val split: Boolean,
    val bounce: Boolean, val clear: Float, val pick: ((MorphPrepareContext) -> MaskSide)? = null,
) {
    init {
        require(step in 0f..1f) { "stagger must be between 0 and 1" }
        require(clear in 0f..1f) { "clear must be between 0 and 1" }
    }

    fun build() = morphPlugin("mask", extends = standard(), key = this) {
        letters = split
        runs {
            claim { _, _ -> true }
            enter(null)
            exit(null)
        }
        prepare { change ->
            val selected = pick?.invoke(change) ?: side
            val edge = when {
                selected != MaskSide.Auto -> selected
                figure(change.toText) < figure(change.fromText) -> MaskSide.Above
                else -> MaskSide.Below
            }
            val lines = if (cascade == MaskCascade.Line) change.toText.indices.filter { change.toText[it] == '\n' } else emptyList()
            MaskState(edge, lines)
        }
        text {
            slot = SlotInk.Glyphs("ÅÉÖbdfghjklpqtyÿ")
            enter {
                val d = delta
                from(offsetX = d.x, offsetY = d.y)
                val info = state as MaskState
                val wait = if (cascade == MaskCascade.Line) {
                    val line = info.lines.binarySearch(segment.index).inv()
                    duration * (line * 0.12)
                } else stagger(step, cap = 0.25f)
                travel(info.edge, duration * clear.toDouble() + wait)
            }
            exit {
                if (index < 0) {
                    discard()
                    return@exit
                }
                if (clear > 0f) {
                    trackDuration = duration * (clear * 1.6)
                    trackEase = Clear
                }
                travel((state as MaskState).edge, kotlin.time.Duration.ZERO)
            }
        }
    }

    private fun MotionTrackScope.travel(edge: MaskSide, wait: kotlin.time.Duration) {
        val sign = if (edge == MaskSide.Below || edge == MaskSide.Right) 1f else -1f
        val horizontal = edge == MaskSide.Left || edge == MaskSide.Right
        val x = if (horizontal) sign * (cell.width + 0.2f * em) else 0f
        val y = if (horizontal) 0f else sign * lineClear
        if (phase == des.c5inco.torph.compose.MorphPhase.ENTER) {
            from(moverX = x, moverY = y, delay = wait, ease = if (bounce) Overshoot else null)
        } else {
            to(moverX = -x, moverY = -y)
        }
    }
}
