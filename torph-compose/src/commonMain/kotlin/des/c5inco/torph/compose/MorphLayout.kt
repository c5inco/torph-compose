package des.c5inco.torph.compose

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.node.invalidateMeasurement
import androidx.compose.ui.node.invalidateSemantics
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.getTextLayoutResult
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * Sizes the node to the morphing text (animated per [MorphOptions.sizeMode]), emits [FirstBaseline]
 * and [LastBaseline] alignment lines, exposes text and layout semantics, and draws the text.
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
 *
 * @param color Optional color override evaluated during the draw phase, avoiding relayout on color
 *   changes. When null or returning [androidx.compose.ui.graphics.Color.Unspecified], [style]'s
 *   color or brush is used.
 * @param onTextLayout Called whenever a new [TextLayoutResult] is calculated.
 */
public fun Modifier.textMorph(
    state: TextMorphState,
    text: String,
    style: TextStyle = TextStyle.Default,
    options: MorphOptions = MorphOptions(),
    color: ColorProducer? = null,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    onAnimationStart: (() -> Unit)? = null,
    onAnimationComplete: (() -> Unit)? = null,
    onAnimationCancel: (() -> Unit)? = null,
): Modifier = textMorphModifier(
    state = state,
    text = text,
    style = style,
    options = options,
    color = color,
    explicitColor = Color.Unspecified,
    onTextLayout = onTextLayout,
    onAnimationStart = onAnimationStart,
    onAnimationComplete = onAnimationComplete,
    onAnimationCancel = onAnimationCancel,
)

internal fun Modifier.textMorphModifier(
    state: TextMorphState,
    text: String,
    style: TextStyle,
    options: MorphOptions,
    color: ColorProducer?,
    explicitColor: Color,
    onTextLayout: ((TextLayoutResult) -> Unit)?,
    onAnimationStart: (() -> Unit)?,
    onAnimationComplete: (() -> Unit)?,
    onAnimationCancel: (() -> Unit)?,
): Modifier = this
    .then(
        MorphElement(
            state = state,
            text = text,
            style = style,
            options = options,
            color = color,
            explicitColor = explicitColor,
            onTextLayout = onTextLayout,
            onAnimationStart = onAnimationStart,
            onAnimationComplete = onAnimationComplete,
            onAnimationCancel = onAnimationCancel,
        ),
    )
    .graphicsLayer()
    .then(MorphDrawElement(state))
    .then(MorphInkPaddingElement(state))

private data class MorphElement(
    val state: TextMorphState,
    val text: String,
    val style: TextStyle,
    val options: MorphOptions,
    val color: ColorProducer?,
    val explicitColor: Color,
    val onTextLayout: ((TextLayoutResult) -> Unit)?,
    val onAnimationStart: (() -> Unit)?,
    val onAnimationComplete: (() -> Unit)?,
    val onAnimationCancel: (() -> Unit)?,
) : ModifierNodeElement<MorphNode>() {
    override fun create(): MorphNode = MorphNode(this)
    override fun update(node: MorphNode) = node.update(this)
    override fun InspectorInfo.inspectableProperties() { name = "textMorph" }
}

private data class MorphDrawElement(val state: TextMorphState) : ModifierNodeElement<MorphDrawNode>() {
    override fun create(): MorphDrawNode = MorphDrawNode(state)
    override fun update(node: MorphDrawNode) { node.state = state }
    override fun InspectorInfo.inspectableProperties() { name = "textMorphDraw" }
}

private class MorphDrawNode(var state: TextMorphState) : Modifier.Node(), DrawModifierNode {
    override fun ContentDrawScope.draw() {
        translate(state.inkLeft.toFloat(), state.inkTop.toFloat()) { state.draw(this) }
        drawContent()
    }
}

private data class MorphInkPaddingElement(val state: TextMorphState) : ModifierNodeElement<MorphInkPaddingNode>() {
    override fun create(): MorphInkPaddingNode = MorphInkPaddingNode(state)
    override fun update(node: MorphInkPaddingNode) { node.state = state }
    override fun InspectorInfo.inspectableProperties() { name = "textMorphInkPadding" }
}

private class MorphInkPaddingNode(var state: TextMorphState) : Modifier.Node(), LayoutModifierNode {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val width = if (constraints.hasBoundedWidth) (constraints.maxWidth - state.inkLeft - state.inkRight).coerceAtLeast(0) else 0
        val height = if (constraints.hasBoundedHeight) (constraints.maxHeight - state.inkTop - state.inkBottom).coerceAtLeast(0) else 0
        val placeable = measurable.measure(Constraints.fixed(width, height))
        return layout(
            if (constraints.hasBoundedWidth) constraints.maxWidth else placeable.width,
            if (constraints.hasBoundedHeight) constraints.maxHeight else placeable.height,
        ) { placeable.place(state.inkLeft, state.inkTop) }
    }
}

private class MorphNode(private var inputs: MorphElement) : Modifier.Node(), LayoutModifierNode, SemanticsModifierNode {
    override val shouldAutoInvalidate: Boolean get() = false

    private val state get() = inputs.state
    private var bound = false
    private var cachedFirstBaseline = Int.MIN_VALUE
    private var cachedLastBaseline = Int.MIN_VALUE
    private var baselineCache: Map<AlignmentLine, Int>? = null

    override fun onAttach() = bind(invalidateMeasure = false)
    override fun onDetach() = unbind()

    private fun bind(invalidateMeasure: Boolean) {
        // A sibling may still own this state until its update in the same apply pass.
        if (state.attached) {
            sideEffect { if (isAttached && !bound) attachState(invalidateMeasure = true) }
        } else {
            attachState(invalidateMeasure = invalidateMeasure)
        }
    }

    private fun attachState(invalidateMeasure: Boolean) {
        state.attach()
        bound = true
        state.onSemanticsChanged = { if (isAttached) invalidateSemantics() }
        applyInputs()
        if (isAttached) {
            if (invalidateMeasure) invalidateMeasurement()
            invalidateSemantics()
        }
    }

    private fun unbind() {
        if (bound) {
            bound = false
            state.onSemanticsChanged = null
            state.detach()
        }
    }

    fun update(next: MorphElement) {
        val prev = inputs
        val stateChanged = prev.state !== next.state
        val prevFixed = if (prev.options.autoSize is MorphAutoSize.Styles) prev.explicitColor else Color.Unspecified
        val nextFixed = if (next.options.autoSize is MorphAutoSize.Styles) next.explicitColor else Color.Unspecified
        val layoutChanged = prev.text != next.text || prev.style != next.style || prev.options != next.options || prevFixed != nextFixed
        if (stateChanged) unbind()
        inputs = next
        if (bound) {
            applyInputs()
            if (layoutChanged && isAttached) invalidateMeasurement()
        } else if (isAttached && stateChanged) {
            bind(invalidateMeasure = true)
        }
    }

    private fun applyInputs() {
        state.text = inputs.text
        state.style = inputs.style
        state.options = inputs.options
        state.colorProducer = inputs.color
        state.explicitColor = inputs.explicitColor
        state.onTextLayout = inputs.onTextLayout
        state.onAnimationStart = inputs.onAnimationStart
        state.onAnimationComplete = inputs.onAnimationComplete
        state.onAnimationCancel = inputs.onAnimationCancel
    }

    override fun SemanticsPropertyReceiver.applySemantics() {
        text = AnnotatedString(state.accessibleText)
        getTextLayoutResult { list ->
            val result = state.semanticLayout
            if (result != null && result.layoutInput.text.text == state.accessibleText) {
                list.add(state.semanticLayoutResult(result))
                true
            } else {
                false
            }
        }
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val size = state.measure(constraints, layoutDirection)
        val fontSize = state.layoutResult?.layoutInput?.style?.fontSize ?: state.style.fontSize
        val emPx = when {
            fontSize.isSp -> fontSize.toPx()
            fontSize.isEm -> fontSize.value * 14.sp.toPx()
            else -> 14.sp.toPx()
        }
        state.updateInkBleed(size, emPx)
        val left = state.inkLeft
        val top = state.inkTop
        val placeable = measurable.measure(
            Constraints.fixed(left + state.inkRight + size.width, top + state.inkBottom + size.height),
        )
        val result = state.layoutResult
        return if (result != null) {
            val first = result.firstBaseline.roundToInt()
            val last = result.lastBaseline.roundToInt()
            val lines = if (baselineCache != null && cachedFirstBaseline == first && cachedLastBaseline == last) {
                baselineCache!!
            } else {
                mapOf<AlignmentLine, Int>(FirstBaseline to first, LastBaseline to last).also {
                    cachedFirstBaseline = first
                    cachedLastBaseline = last
                    baselineCache = it
                }
            }
            layout(size.width, size.height, lines) { placeable.place(-left, -top) }
        } else {
            layout(size.width, size.height) { placeable.place(-left, -top) }
        }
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
