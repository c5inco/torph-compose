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
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp

/**
 * Sizes the node to the morphing text (animated per [MorphOptions.sizeMode]) and draws it.
 * Set [TextMorphState.text], [TextMorphState.style] and [TextMorphState.options] from composition;
 * this modifier performs measurement and diffing in the layout pass and reads animatables only in
 * layout and draw, never in composition.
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
public fun Modifier.textMorph(state: TextMorphState): Modifier = this
    .then(MorphIntrinsicsElement(state))
    .layout { measurable, constraints ->
        val size = state.measure(constraints, layoutDirection)
        val style = state.style.fontSize
        state.updateInkBleed(size, (if (style.isSp) style else 14.sp).toPx(), layoutDirection)
        val left = state.inkLeft
        val top = state.inkTop
        val placeable = measurable.measure(
            Constraints.fixed(left + state.inkRight + size.width, top + state.inkBottom + size.height),
        )
        layout(size.width, size.height) { placeable.place(-left, -top) }
    }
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

private data class MorphIntrinsicsElement(val state: TextMorphState) : ModifierNodeElement<MorphIntrinsicsNode>() {
    override fun create(): MorphIntrinsicsNode = MorphIntrinsicsNode(state)
    override fun update(node: MorphIntrinsicsNode) { node.state = state }
    override fun InspectorInfo.inspectableProperties() { name = "textMorphIntrinsics" }
}

private class MorphIntrinsicsNode(var state: TextMorphState) : Modifier.Node(), LayoutModifierNode {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) { placeable.place(0, 0) }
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
