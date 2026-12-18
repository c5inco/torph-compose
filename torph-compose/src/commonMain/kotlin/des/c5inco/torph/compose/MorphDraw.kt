package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.sp

/** Per-frame draw: N cached `drawText` calls, no measurement, no allocation on the hot path. */
internal fun TextMorphState.draw(scope: DrawScope) = with(scope) {
    frameTick.intValue // subscribe to the frame loop
    val overrideColor = colorProducer?.takeUnless { it is FixedColorProducer }?.invoke() ?: Color.Unspecified
    deferredLayout?.let {
        drawText(it, color = overrideColor)
        return@with
    }
    val activeStyle = layoutResult?.layoutInput?.style ?: style
    if (paragraphOnly || ((useParagraphFragments || activeStyle.brush != null) && !isAnimating && !options.debug)) {
        layoutResult?.let { drawText(it, color = overrideColor) }
        return@with
    }
    val source = handoffSource
    if (source != null && handoffProgress.value == 0f) {
        drawText(source, color = overrideColor)
        return@with
    }
    if (source == null) {
        drawMorphContent(this, overrideColor)
    } else {
        // Interpolate complete images in an isolated layer. Fading individual overlapping
        // glyphs would change their compositing; ordinary source-over crossfades dim shared ink.
        // Isolating the source too fades its full image (including TextStyle.background).
        drawIntoCanvas { canvas ->
            canvas.saveLayer(handoffBounds, layerPaint)
            try {
                handoffPaint.alpha = handoffProgress.value
                canvas.saveLayer(handoffBounds, handoffPaint)
                try { drawMorphContent(this, overrideColor) } finally { canvas.restore() }
                sourceHandoffPaint.alpha = 1f - handoffProgress.value
                canvas.saveLayer(handoffBounds, sourceHandoffPaint)
                try { drawText(source, color = overrideColor) } finally { canvas.restore() }
            } finally { canvas.restore() }
        }
    }
}

private val handoffPaint = Paint()
private val sourceHandoffPaint = Paint().apply { blendMode = BlendMode.Plus }

private fun TextMorphState.drawMorphContent(scope: DrawScope, overrideColor: Color) {
    val activeStyle = layoutResult?.layoutInput?.style ?: style
    val brush = if (!overrideColor.isSpecified) activeStyle.brush else null
    val brushAlpha = (activeStyle.alpha.takeIf { !it.isNaN() } ?: 1f).coerceIn(0f, 1f)
    if (brush == null || options.debug || activeStyle.shadow != null || activeStyle.background.isSpecified ||
        hasCustomPainter() || !allSegmentsShareBrush(brush, brushAlpha)) {
        drawLiveSegments(scope, overrideColor)
        return
    }
    if (brush is SolidColor) {
        val color = if (brush.value.isSpecified) {
            brush.value.copy(alpha = (brush.value.alpha * brushAlpha).coerceIn(0f, 1f))
        } else {
            overrideColor
        }
        drawLiveSegments(scope, color)
        return
    }
    val full = layoutResult
    val brushW = full?.multiParagraph?.width ?: scope.size.width
    val brushH = full?.multiParagraph?.height ?: scope.size.height
    if (brushW <= 0f || brushH <= 0f) {
        drawLiveSegments(scope, overrideColor)
        return
    }
    val canvas = scope.drawContext.canvas
    val left = -inkLeft.toFloat()
    val top = -inkTop.toFloat()
    val right = scope.size.width - inkLeft.toFloat()
    val bottom = scope.size.height - inkTop.toFloat()
    canvas.inkSaveLayer(left, top, right, bottom)
    try {
        drawLiveSegments(scope, Color.Black)
        if (brush is ShaderBrush) {
            val paint = paragraphBrushPaint(brush, brushW, brushH, brushAlpha)
            canvas.drawRect(left, top, right, bottom, paint)
        } else {
            scope.drawRect(
                brush = brush,
                topLeft = Offset(left, top),
                size = Size(right - left, bottom - top),
                alpha = brushAlpha,
                blendMode = BlendMode.SrcIn,
            )
        }
    } finally {
        canvas.inkRestore()
    }
}

private fun TextMorphState.hasCustomPainter(): Boolean =
    hasCustomPainterIn(live, splitInk)

private fun TextMorphState.allSegmentsShareBrush(brush: Brush, alpha: Float): Boolean =
    segmentsShareBrush(live, brush, alpha) && splitInkShareBrush(splitInk, brush, alpha)

private fun segmentsShareBrush(list: List<LiveSegment>, brush: Brush, alpha: Float): Boolean {
    for (i in 0 until list.size) {
        val segStyle = list[i].layout.layoutInput.style
        val segAlpha = (segStyle.alpha.takeIf { !it.isNaN() } ?: 1f).coerceIn(0f, 1f)
        if (segStyle.brush != brush || segAlpha != alpha || segStyle.shadow != null || segStyle.background.isSpecified) {
            return false
        }
    }
    return true
}

private fun splitInkShareBrush(groups: List<SplitInk>, brush: Brush, alpha: Float): Boolean {
    for (i in 0 until groups.size) {
        val group = groups[i]
        val parentStyle = group.parent.layout.layoutInput.style
        val parentAlpha = (parentStyle.alpha.takeIf { !it.isNaN() } ?: 1f).coerceIn(0f, 1f)
        if (parentStyle.brush != brush || parentAlpha != alpha || parentStyle.shadow != null || parentStyle.background.isSpecified) {
            return false
        }
        if (!segmentsShareBrush(group.children, brush, alpha)) return false
    }
    return true
}

private fun hasCustomPainterIn(list: List<LiveSegment>, groups: List<SplitInk>): Boolean {
    for (i in 0 until list.size) {
        if (list[i].motion?.painted != null) return true
    }
    for (i in 0 until groups.size) {
        val g = groups[i]
        if (g.parent.motion?.painted != null) return true
        if (hasCustomPainterIn(g.children, g.nested)) return true
    }
    return false
}

internal fun TextMorphState.drawLiveSegments(scope: DrawScope, overrideColor: Color = Color.Unspecified) {
    val canvas = scope.drawContext.canvas
    val count = canvas.inkSaveCount()
    try {
        for (j in splitInk.lastIndex downTo 0) splitInk[j].measureInk()
        drawGroup(scope, null, overrideColor)
    } catch (failure: PainterFailure) {
        canvas.inkRestoreToCount(count)
        recoverPainter()
        throw failure.error
    }
}

// Scale the complete cell, including its mask and any plugin transforms, around the same
// baseline and line origin used by rebasePersisting. The target layout stays immutable.
private inline fun DrawScope.withFontScale(ls: LiveSegment, block: () -> Unit) {
    val factor = ls.fontScale
    if (factor == 1f) return block()
    val slice = ls.paragraphSlice
    val left = if (slice == null) ls.layout.getLineLeft(0) else 0f
    val baseline = slice?.baseline ?: ls.layout.firstBaseline
    scale(factor, factor, Offset(ls.x.value + left, ls.y.value + baseline)) { block() }
}

private fun TextMorphState.drawGroup(scope: DrawScope, group: SplitInk?, overrideColor: Color): Unit = with(scope) {
    val list = group?.children ?: live
    val groups = group?.nested ?: splitInk
    val debug = options.debug
    val clipSpec = options.clip
    for (j in groups.indices) {
        val ink = groups[j]
        val parent = ink.parent
        if (parent.split !== group) continue
        val canvas = drawContext.canvas
        val weight = (ink.progress.value * 255).toInt()
        // Add two complete images in isolation. A nested split belongs to the child
        // image, so the outer weight is applied exactly once to all its descendants.
        val bounds = if (ink.useCanvasClip) null else ink.bounds
        canvas.inkSaveLayer(bounds)
        canvas.inkSaveLayerAlpha(bounds, 255 - weight)
        withFontScale(parent) {
            drawSegment(parent, parent.x.value, parent.y.value, parent.scale.value, parent.alpha.value, this@drawGroup, overrideColor)
        }
        canvas.inkRestore()
        if (weight > 0) {
            canvas.inkSaveAddLayer(bounds, weight)
            drawGroup(scope, ink, overrideColor)
            canvas.inkRestore()
        }
        canvas.inkRestore()
    }
    var i = 0
    val n = list.size
    while (i < n) {
        val ls = list[i]
        i++
        if (ls.segment.isNewline) continue
        val alpha = ls.alpha.value
        if (alpha <= 0.001f && !debug) continue
        if (ls.split !== group) continue
        withFontScale(ls) { drawCell(ls, alpha, clipSpec, debug, this@drawGroup, overrideColor) }
    }
}

private fun DrawScope.drawCell(ls: LiveSegment, alpha: Float, clipSpec: MorphClip, debug: Boolean, state: TextMorphState, overrideColor: Color) =
    with(state) {
        val x = ls.x.value
        val y = ls.y.value
        val strip = ls.strip
        if (strip != null) {
            if (ls.motion?.slot != null) {
                val cell = if (ls.exiting) ls.clip else null
                if (cell == null || (x == cell.left && y == cell.top)) {
                    withSegmentTransform(ls, x, y, ls.scale.value) {
                        drawStrip(ls, strip, ls.stripProgress.value, x, y, alpha, clipSpec, overrideColor)
                    }
                } else {
                    val padY = cell.height * clipSpec.overflow
                    val outer = ls.softClip(
                        cell.left - ls.width * 0.5f, cell.top - padY, cell.right + ls.width * 0.5f, cell.bottom + padY,
                        padY + cell.height * clipSpec.inset,
                    )
                    drawWithSoftClip(outer) {
                        withSegmentTransform(ls, x, y, ls.scale.value) {
                            drawStrip(ls, strip, ls.stripProgress.value, x, y, alpha, clipSpec, overrideColor)
                        }
                    }
                }
                if (debug) drawDebug(textMeasurer, ls, x, y)
                return@with
            }
            val h = ls.cell.height
            val padY = h * clipSpec.overflow
            val cell = if (ls.exiting) ls.clip else null
            val left = cell?.left ?: x
            val top = cell?.top ?: y
            val softClip = ls.softClip(left - ls.width * 0.5f, top - padY, left + ls.width * 1.5f, top + h + padY, padY + h * clipSpec.inset)
            drawWithSoftClip(softClip) {
                withSegmentTransform(ls, x, y, ls.scale.value) {
                    if (cell == null) drawStrip(ls, strip, ls.stripProgress.value, x, y, alpha, clipSpec, overrideColor)
                    else {
                        // Move only the visible slice of a frozen wheel through the fixed cell.
                        clipRect(x - ls.width * 0.5f, y - padY, x + ls.width * 1.5f, y + h + padY) {
                            drawStrip(ls, strip, ls.stripProgress.value, x, y, alpha, clipSpec, overrideColor)
                        }
                    }
                }
            }
        } else {
            val clip = ls.clip
            if (clip != null) {
                val padY = clip.height * clipSpec.overflow
                val softClip = ls.softClip(
                    clip.left - ls.width * 0.5f, clip.top - padY, clip.right + ls.width * 0.5f, clip.bottom + padY,
                    padY + clip.height * clipSpec.inset,
                )
                drawWithSoftClip(softClip) {
                    drawSegment(ls, x, y, ls.scale.value, alpha, state, overrideColor)
                }
            } else {
                drawSegment(ls, x, y, ls.scale.value, alpha, state, overrideColor)
            }
        }
        if (debug) drawDebug(textMeasurer, ls, x, y)
    }

private fun DrawScope.drawSegment(ls: LiveSegment, x: Float, y: Float, sc: Float, alpha: Float, state: TextMorphState, overrideColor: Color) {
    withSegmentTransform(ls, x, y, sc) {
        val m = ls.motion
        val painted = m?.painted
        val canvas = drawContext.canvas
        when {
            effectApiLevel >= 31 && m?.blurred != null && m.blur.value > 0.25f && canvas.drawsBlur -> {
                val ink = m.blurred!!
                ink.recordPainted(painted, overrideColor)
                ink.draw(canvas, x, y, alpha, m.blur.value)
            }
            painted != null -> painted.draw(this, x, y, alpha, overrideColor)
            else -> drawSegmentContent(ls, x, y, alpha, overrideColor)
        }
        if (m != null) {
            val caret = m.caret.value
            if (caret > 0.001f) {
                // Read only while a caret shows, so the default look's draw reads no more state than before.
                drawRect(
                    overrideColor.takeOrElse {
                        ls.layout.layoutInput.style.color.takeOrElse { state.style.color.takeOrElse { Color.Black } }
                    },
                    topLeft = Offset(x + ls.width, y),
                    size = Size(m.caretWidth, ls.height),
                    alpha = (alpha * caret).coerceIn(0f, 1f),
                )
            }
        }
    }
}

/**
 * Draws [block] scaled by [sc] about the segment's centre, as the default look always has, or, once
 * a plugin gave it [LiveSegment.motion], scaled per axis and rotated about its origin.
 */
private inline fun DrawScope.withSegmentTransform(ls: LiveSegment, x: Float, y: Float, sc: Float, block: DrawScope.() -> Unit) {
    val m = ls.motion
    if (m == null) {
        if (sc == 1f) {
            block()
        } else {
            scale(sc, sc, pivot = Offset(x + ls.width / 2f, y + ls.height / 2f)) { block() }
        }
        return
    }
    val sx = sc * m.scaleX.value
    val sy = sc * m.scaleY.value
    val degrees = m.rotation.value
    if (sx == 1f && sy == 1f && degrees == 0f && m.projection == null) {
        withMover(ls, m, x, y, block)
        return
    }
    val pivot = Offset(x + ls.width * m.originX, y + ls.height * m.originY)
    withTransform({
        // Canvas order: points rotate first, then scale, as CSS `scale(...) rotate(...)` does.
        scale(sx, sy, pivot)
        rotate(degrees, pivot)
        m.projection?.apply(this@withSegmentTransform.drawContext.canvas, pivot, m)
    }) { withMover(ls, m, x, y, block) }
}

/** The mask follows only the outer box. Cache its gradient in box-local coordinates. */
private inline fun DrawScope.withMover(ls: LiveSegment, m: SegmentMotion, x: Float, y: Float, block: DrawScope.() -> Unit) {
    val slot = m.slot
    if (slot == null) {
        block()
        return
    }
    val wheel = ls.strip as? WheelStrip
    val h = if (wheel != null && wheel.pitch > 0f) wheel.pitch else ls.cell.height
    val baseline = if (wheel != null && wheel.pitch > 0f) wheel.baseline else slot.baseline
    val mask = slot.mask
    val pad = if (mask === SlotMask.Hard || slot.horizontal) 0f else ls.width * 0.5f
    val left = slot.slotLeft - pad
    val right = slot.slotLeft + ls.cell.width + pad
    val gridTop = slot.slotTop + slot.baseline - baseline
    val top = gridTop - mask.top(h, baseline)
    val bottom = gridTop + h + mask.bottom(h, baseline)
    val band = mask.band(h)
    translate(x, y) {
        if (wheel != null && mask.wide && band > 0f) {
            val inner = softClip(slot.softClip, left, top, right, bottom, band)
            slot.softClip = inner
            // At rest even the destination's shadow must be able to extend outside the
            // window. Ease the mask itself out, rather than cropping the resting glyph.
            val strength = wheel.neighbourAlpha(ls.stripProgress.value)
            val canvas = drawContext.canvas
            // A recording canvas may report only the node's bounds even when its layer
            // doesn't clip. Include the full window and any resting shadow in the layer.
            val l = left - wheel.shadowSide
            val r = right + wheel.shadowSide
            val t = top - wheel.shadowAbove
            val b = bottom + wheel.shadowBelow
            canvas.inkSaveLayer(l, t, r, b)
            translate(slot.moverX.value - x, slot.moverY.value - y, block)
            drawRect(inner.inverse, Offset(l, t), Size(r - l, b - t),
                alpha = strength, blendMode = BlendMode.DstOut)
            canvas.inkRestore()
            return@translate
        }
        clipRect(left, top, right, bottom) {
            if (band <= 0f) {
                translate(slot.moverX.value - x, slot.moverY.value - y, block)
            } else {
                val inner = softClip(slot.softClip, left, top, right, bottom, band)
                slot.softClip = inner
                drawWithSoftClip(inner) {
                    translate(slot.moverX.value - x, slot.moverY.value - y, block)
                }
            }
        }
    }
}

private fun effectiveDrawAlpha(layout: TextLayoutResult, alpha: Float, color: Color): Float {
    val segStyle = layout.layoutInput.style
    return if (!color.isSpecified && segStyle.brush != null) {
        (alpha * (segStyle.alpha.takeIf { !it.isNaN() } ?: 1f).coerceIn(0f, 1f)).coerceIn(0f, 1f)
    } else {
        alpha
    }
}

private fun backgroundFadePad(style: TextStyle, shadow: androidx.compose.ui.graphics.Shadow?, width: Float, height: Float): Float {
    val activeShadow = shadow ?: style.shadow
    val shadowPad = if (activeShadow != null) {
        activeShadow.blurRadius + maxOf(kotlin.math.abs(activeShadow.offset.x), kotlin.math.abs(activeShadow.offset.y))
    } else 0f
    return maxOf(width, height) * 0.5f + shadowPad
}

internal fun DrawScope.drawSegmentContent(ls: LiveSegment, x: Float, y: Float, alpha: Float, color: Color = Color.Unspecified,
                                          shadow: androidx.compose.ui.graphics.Shadow? = null) {
    if (alpha <= 0f) return
    val segStyle = ls.layout.layoutInput.style
    val slice = ls.paragraphSlice
    // drawText(alpha = ...) fades foreground ink but not TextStyle.background; isolate in an alpha layer.
    val fadedLayer = segStyle.background.isSpecified && alpha < 1f
    val effectiveAlpha = effectiveDrawAlpha(ls.layout, if (fadedLayer) 1f else alpha, color)
    if (fadedLayer) {
        val w = if (slice == null) maxOf(ls.width, ls.layout.size.width.toFloat()) else ls.width
        val h = if (slice == null) maxOf(ls.height, ls.layout.size.height.toFloat()) else ls.height
        val pad = backgroundFadePad(segStyle, shadow, w, h)
        drawContext.canvas.inkSaveLayerAlpha(
            x - pad, y - pad, x + w + pad, y + h + pad,
            (alpha.coerceIn(0f, 1f) * 255f).toInt(),
        )
    }
    try {
        if (slice == null) {
            drawText(ls.layout, color = color, topLeft = Offset(x, y), alpha = effectiveAlpha, shadow = shadow)
        } else {
            translate(x - slice.bounds.left, y - slice.bounds.top) {
                // Under perspective the open ends of a paragraph slice can cross the camera
                // plane. Android 7 then clips the opposite side, exposing neighbouring glyphs.
                val pad = if (ls.motion?.projection != null) minOf(ls.width, ls.height) * 0.5f else 1_000_000f
                val left = slice.bounds.left - pad
                val right = slice.bounds.right + pad
                val top = slice.bounds.top - pad
                val bottom = slice.bounds.bottom + pad
                val rect = slice.clipRect
                if (rect != null) {
                    clipRect(maxOf(rect.left, left), maxOf(rect.top, top), minOf(rect.right, right), minOf(rect.bottom, bottom)) {
                        drawText(ls.layout, color = color, alpha = effectiveAlpha, shadow = shadow)
                    }
                } else {
                    val intervals = checkNotNull(slice.clipIntervals)
                    var i = 0
                    while (i < intervals.size) {
                        clipRect(maxOf(intervals[i], left), top, minOf(intervals[i + 1], right), bottom) {
                            drawText(ls.layout, color = color, alpha = effectiveAlpha, shadow = shadow)
                        }
                        i += 2
                    }
                }
            }
        }
    } finally {
        if (fadedLayer) drawContext.canvas.restore()
    }
}

/** Odometer: digit k sits k - progress cells away from the target, in the roll direction. */
private fun DrawScope.drawStrip(
    ls: LiveSegment, strip: List<TextLayoutResult>, progress: Float, x: Float, y: Float, alpha: Float, clip: MorphClip,
    color: Color = Color.Unspecified,
) {
    val m = ls.motion
    if (effectApiLevel >= 31 && m?.blurred != null && m.blur.value > 0.25f && drawContext.canvas.drawsBlur) {
        val ink = m.blurred!!
        ink.recordRows(strip, progress, clip, color)
        ink.draw(drawContext.canvas, x, y, alpha, m.blur.value)
    } else drawRows(ls, strip, progress, x, y, alpha, clip, color)
}

internal fun DrawScope.drawRows(
    ls: LiveSegment, strip: List<TextLayoutResult>, progress: Float, x: Float, y: Float, alpha: Float, clip: MorphClip,
    color: Color = Color.Unspecified,
) {
    val wheel = strip as? WheelStrip
    val h = if (wheel != null && wheel.pitch > 0f) wheel.pitch else ls.cell.height
    val centerX = x + ls.width / 2f
    val slice = ls.paragraphSlice
    val first: Int
    val last: Int
    val pair = kotlin.math.floor(progress).toInt()
    val wide = wheel != null && clip.overflow > MorphClip.Default.overflow
    if (wheel == null) {
        first = (progress - 1f).toInt().coerceAtLeast(0)
        last = (progress + 2f).toInt().coerceAtMost(strip.size - 1)
    } else if (!wide) {
        first = pair
        last = pair + 1
    } else {
        // The local clip already includes the slot, mover and any fixed exit window. A wide
        // mask can expose both neighbours, including rows beyond either end of the roll.
        if (h <= 0f) return
        // Each fallback font has its own baseline. The destination uses the paragraph slice.
        val top = if (slice == null) y else y + minOf(0f, slice.baseline - wheel.above)
        val bottom = if (slice == null) y + wheel.rowHeight else y + maxOf(slice.bounds.height, slice.baseline + wheel.below)
        val slot = ls.motion?.slot
        val start = y + (slot?.slotTop ?: 0f) - (slot?.moverY?.value ?: 0f)
        val a = progress + ls.stripRoll * (start - h * clip.overflow - bottom - wheel.shadowBelow) / h
        val b = progress + ls.stripRoll * (start + h * (1 + clip.overflow) - top + wheel.shadowAbove) / h
        first = minOf(pair, kotlin.math.ceil(minOf(a, b)).toInt())
        last = maxOf(pair + 1, kotlin.math.floor(maxOf(a, b)).toInt())
    }
    val exposure = if (wide) wheel.neighbourAlpha(progress) else 1f
    var k = first
    while (k <= last) {
        // Distance, not membership of the floor/ceil pair, is continuous across a row
        // boundary. Composite the whole row so shadows and brushes fade with the ink.
        val opacity = maxOf(exposure, 1f - 2f * kotlin.math.abs(k - progress))
        if (opacity <= 0f) {
            if (k == last) break
            k++
            continue
        }
        val layout = wheel?.row(k) ?: strip[k]
        if (opacity < 1f && kotlin.math.abs(k - progress) >= 0.5f) {
            val slot = ls.motion?.slot
            val start = y + (slot?.slotTop ?: 0f) - (slot?.moverY?.value ?: 0f)
            drawContext.canvas.save()
            drawContext.canvas.clipRect(x - ls.width, start - h * clip.overflow, x + 2 * ls.width, start + h * (1 + clip.overflow))
        }
        if (opacity < 1f) {
            val pad = checkNotNull(wheel)
            drawContext.canvas.inkSaveLayerAlpha(
                x - ls.width - pad.shadowSide, y - h * (1f + clip.overflow) - pad.shadowAbove,
                x + 2 * ls.width + pad.shadowSide, y + h * (2f + clip.overflow) + pad.shadowBelow,
                (255 * opacity).toInt())
        }
        val dy = y + (slice?.baseline?.minus(layout.firstBaseline) ?: 0f) + ls.stripRoll * (k - progress) * h
        val dx = if (slice == null) centerX - layout.size.width / 2f
            else centerX - (layout.getLineRight(0) - layout.getLineLeft(0)) / 2f - layout.getLineLeft(0)
        if (k == strip.lastIndex && slice != null) {
            drawSegmentContent(ls, x, y + ls.stripRoll * (k - progress) * h, alpha, color)
        } else if (alpha > 0f) {
            val rowStyle = layout.layoutInput.style
            val rowFadedLayer = rowStyle.background.isSpecified && alpha < 1f
            val rowAlpha = effectiveDrawAlpha(layout, if (rowFadedLayer) 1f else alpha, color)
            if (rowFadedLayer) {
                val rw = layout.size.width.toFloat()
                val rh = layout.size.height.toFloat()
                val pad = backgroundFadePad(rowStyle, null, rw, rh)
                drawContext.canvas.inkSaveLayerAlpha(
                    dx - pad, dy - pad, dx + rw + pad, dy + rh + pad,
                    (alpha.coerceIn(0f, 1f) * 255f).toInt(),
                )
            }
            try {
                drawText(layout, color = color, topLeft = Offset(dx, dy), alpha = rowAlpha)
            } finally {
                if (rowFadedLayer) drawContext.canvas.restore()
            }
        }
        if (opacity < 1f) drawContext.canvas.restore()
        if (opacity < 1f && kotlin.math.abs(k - progress) >= 0.5f) drawContext.canvas.restore()
        if (k == last) break
        k++
    }
}

private val layerPaint = Paint()

/** A layer's bounds and the vertical gradient that fades its top and bottom [fadeHeight] out. */
internal class SoftClip(val bounds: Rect, val fadeHeight: Float, val mask: Brush) {
    private var cachedInverse: Brush? = null
    val inverse: Brush get() {
        cachedInverse?.let { return it }
        val band = (fadeHeight / bounds.height).coerceIn(0.01f, 0.49f)
        return Brush.verticalGradient(0f to Color.Black, band to Color.Transparent, 1f - band to Color.Transparent,
            1f to Color.Black, startY = bounds.top, endY = bounds.bottom).also { cachedInverse = it }
    }
}

/**
 * The soft clip for these bounds, reusing the segment's previous one when nothing moved (the usual
 * case: a roll's cell holds still), so the gradient and its shader aren't rebuilt every frame.
 */
private fun LiveSegment.softClip(left: Float, top: Float, right: Float, bottom: Float, fadeHeight: Float): SoftClip =
    softClip(softClip, left, top, right, bottom, fadeHeight).also { softClip = it }

private fun softClip(cached: SoftClip?, left: Float, top: Float, right: Float, bottom: Float, fadeHeight: Float): SoftClip {
    if (cached != null && cached.fadeHeight == fadeHeight && cached.bounds.left == left &&
        cached.bounds.top == top && cached.bounds.right == right && cached.bounds.bottom == bottom
    ) return cached
    val fadeFraction = (fadeHeight / (bottom - top)).coerceIn(0.01f, 0.49f)
    val mask = Brush.verticalGradient(
        0.0f to Color.Transparent,
        fadeFraction to Color.Black,
        (1f - fadeFraction) to Color.Black,
        1.0f to Color.Transparent,
        startY = top,
        endY = bottom,
    )
    return SoftClip(Rect(left, top, right, bottom), fadeHeight, mask)
}

private inline fun DrawScope.drawWithSoftClip(
    softClip: SoftClip,
    drawContent: DrawScope.() -> Unit,
) {
    drawIntoCanvas { canvas ->
        val bounds = softClip.bounds
        canvas.saveLayer(bounds, layerPaint)
        drawContent()
        drawRect(
            brush = softClip.mask,
            topLeft = bounds.topLeft,
            size = bounds.size,
            blendMode = BlendMode.DstIn,
        )
        canvas.restore()
    }
}

private val debugStyle = TextStyle(fontSize = 8.sp)
private val enterColor = Color(0xFF2E7D32)
private val exitColor = Color(0xFFC62828)
private val persistColor = Color(0xFF1565C0)
private val rollColor = Color(0xFFEF6C00)

private fun DrawScope.drawDebug(textMeasurer: TextMeasurer, ls: LiveSegment, x: Float, y: Float) {
    val color = when {
        ls.exiting -> exitColor
        ls.entering -> enterColor
        ls.segment.kind == MorphKinds.DIGIT || ls.segment.kind == MorphKinds.WHEEL_UP || ls.segment.kind == MorphKinds.WHEEL_DOWN -> rollColor
        else -> persistColor
    }
    val offset = Offset(x, y)
    drawRect(color, topLeft = offset, size = Size(ls.width, ls.height), style = Stroke(1f), alpha = 0.9f)
    val label = textMeasurer.measure(AnnotatedString(ls.id.replace('\u0000', ':')), debugStyle, maxLines = 1)
    val labelTop = Offset(x, y - label.size.height)
    drawRect(color, topLeft = labelTop, size = Size(label.size.width.toFloat(), label.size.height.toFloat()), alpha = 0.85f)
    drawText(label, color = Color.White, topLeft = labelTop)
}
