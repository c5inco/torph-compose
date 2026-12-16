package des.c5inco.torph.compose

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp

/**
 * Sizes the node to the morphing text (animated per [MorphOptions.sizeMode]) and draws it.
 * Only one node may use [state] at a time. Detaching cancels an active morph with the latest
 * [onAnimationCancel]. The first layout after attachment displays [text] without animating.
 *
 * The drawing gets its own layer: without one, anything else redrawing in the surrounding layer (a
 * ticking clock next to it, say) re-records every segment, and every animation frame here re-records
 * everything around it.
 *
 * While a morph runs, ink can reach past the animated size: a leaving word fades out beyond a
 * shrinking width, and blur, glow, rises and falls bleed past the line. The layer is drawn only within
 * its own bounds, so it is grown around the node until the morph settles. Modifiers after this one
 * still see the node's own size and place.
 */
public fun Modifier.textMorph(
    state: TextMorphState,
    text: String,
    style: TextStyle = TextStyle.Default,
    options: MorphOptions = MorphOptions(),
    onAnimationStart: (() -> Unit)? = null,
    onAnimationComplete: (() -> Unit)? = null,
    onAnimationCancel: (() -> Unit)? = null,
): Modifier = this
    .then(MorphElement(state, text, style, options, onAnimationStart, onAnimationComplete, onAnimationCancel))
    .graphicsLayer()
    .drawBehind { translate(state.inkLeft.toFloat(), state.inkTop.toFloat()) { state.draw(this) } }
    .layout { measurable, constraints ->
        val width = if (constraints.hasBoundedWidth) (constraints.maxWidth - state.inkLeft - state.inkRight).coerceAtLeast(0) else 0
        val height = if (constraints.hasBoundedHeight) (constraints.maxHeight - state.inkTop - state.inkBottom).coerceAtLeast(0) else 0
        val placeable = measurable.measure(Constraints.fixed(width, height))
        layout(
            if (constraints.hasBoundedWidth) constraints.maxWidth else placeable.width,
            if (constraints.hasBoundedHeight) constraints.maxHeight else placeable.height,
        ) { placeable.place(state.inkLeft, state.inkTop) }
    }

private data class MorphElement(
    val state: TextMorphState,
    val text: String,
    val style: TextStyle,
    val options: MorphOptions,
    val onAnimationStart: (() -> Unit)?,
    val onAnimationComplete: (() -> Unit)?,
    val onAnimationCancel: (() -> Unit)?,
) : ModifierNodeElement<MorphNode>() {
    override fun create(): MorphNode = MorphNode(this)
    override fun update(node: MorphNode) = node.update(this)
    override fun InspectorInfo.inspectableProperties() { name = "textMorph" }
}

private class MorphNode(private var inputs: MorphElement) : Modifier.Node(), LayoutModifierNode {
    private val state get() = inputs.state
    private var bound = false

    override fun onAttach() = bind()
    override fun onDetach() = unbind()

    private fun bind() {
        // A sibling may still own this state until its update in the same apply pass.
        if (state.attached) {
            sideEffect { if (isAttached && !bound) attachState() }
        } else {
            attachState()
        }
    }

    private fun attachState() {
        state.attach()
        bound = true
        applyInputs()
    }

    private fun unbind() {
        if (bound) {
            bound = false
            state.detach()
        }
    }

    fun update(next: MorphElement) {
        val changed = state !== next.state
        if (changed) unbind()
        inputs = next
        if (bound) applyInputs() else if (isAttached && changed) bind()
    }

    private fun applyInputs() {
        state.text = inputs.text
        state.style = inputs.style
        state.options = inputs.options
        state.onAnimationStart = inputs.onAnimationStart
        state.onAnimationComplete = inputs.onAnimationComplete
        state.onAnimationCancel = inputs.onAnimationCancel
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val size = state.measure(constraints, layoutDirection)
        val fontSize = state.style.fontSize
        state.updateInkBleed(size, (if (fontSize.isSp) fontSize else 14.sp).toPx(), layoutDirection)
        val left = state.inkLeft
        val top = state.inkTop
        val placeable = measurable.measure(
            Constraints.fixed(left + state.inkRight + size.width, top + state.inkBottom + size.height),
        )
        return layout(size.width, size.height) { placeable.place(-left, -top) }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int): Int =
        state.measureIntrinsicWidth(min = true, direction = layoutDirection)

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int): Int =
        state.measureIntrinsicWidth(min = false, direction = layoutDirection)

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int): Int =
        state.measureIntrinsicHeight(width, layoutDirection)

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int): Int =
        state.measureIntrinsicHeight(width, layoutDirection)
}
