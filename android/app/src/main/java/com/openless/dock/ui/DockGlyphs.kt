package com.openless.dock.ui

import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.RectF as AndroidRectF
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.openless.dock.model.DictationState
import com.openless.dock.model.DockButtonKind
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Shared vector glyph renderer matching Windows OpenLess Dock (ModernControls.cs GlyphRenderer)
 * pixel-for-pixel across both the hardware Canvas floating overlay and Jetpack Compose Settings UI.
 */
object DockGlyphs {

    fun drawOnCanvas(
        canvas: AndroidCanvas,
        kind: DockButtonKind,
        box: AndroidRectF,
        color: Int,
        strokeWidth: Float,
        dictationState: DictationState = DictationState.Idle,
        pulsePhase: Float = 0f,
        strokePaint: AndroidPaint,
        fillPaint: AndroidPaint,
        pointRight: Boolean = true,
    ) {
        val cx = box.centerX()
        val cy = box.centerY()
        val s = min(box.width(), box.height())

        strokePaint.color = color
        strokePaint.strokeWidth = strokeWidth
        strokePaint.style = AndroidPaint.Style.STROKE
        strokePaint.strokeCap = AndroidPaint.Cap.ROUND
        strokePaint.strokeJoin = AndroidPaint.Join.ROUND

        fillPaint.color = color
        fillPaint.style = AndroidPaint.Style.FILL

        when (kind) {
            DockButtonKind.Voice -> {
                when (dictationState) {
                    DictationState.Recording -> {
                        val sq = s * 0.44f
                        val rad = sq * 0.28f
                        canvas.drawRoundRect(
                            AndroidRectF(cx - sq / 2f, cy - sq / 2f, cx + sq / 2f, cy + sq / 2f),
                            rad,
                            rad,
                            fillPaint,
                        )
                    }
                    DictationState.Processing -> {
                        val dot = s * 0.16f
                        val span = s * 0.30f
                        for (i in -1..1) {
                            val angle = (pulsePhase * 2.0 * Math.PI) + (i + 1) * (Math.PI * 0.65)
                            val dy = (sin(angle) * (s * 0.085f)).toFloat()
                            canvas.drawCircle(cx + i * span, cy + dy, dot / 2f, fillPaint)
                        }
                    }
                    DictationState.Idle -> {
                        val mw = s * 0.32f
                        val mh = s * 0.48f
                        val topY = cy - s * 0.40f
                        canvas.drawRoundRect(
                            AndroidRectF(cx - mw / 2f, topY, cx + mw / 2f, topY + mh),
                            mw / 2f,
                            mw / 2f,
                            strokePaint,
                        )
                        val aw = s * 0.62f
                        val ah = s * 0.46f
                        canvas.drawArc(
                            AndroidRectF(
                                cx - aw / 2f,
                                cy - s * 0.18f,
                                cx + aw / 2f,
                                cy - s * 0.18f + ah,
                            ),
                            8f,
                            164f,
                            false,
                            strokePaint,
                        )
                        canvas.drawLine(cx, cy + s * 0.28f, cx, cy + s * 0.43f, strokePaint)
                        canvas.drawLine(cx - s * 0.19f, cy + s * 0.43f, cx + s * 0.19f, cy + s * 0.43f, strokePaint)
                    }
                }
            }

            DockButtonKind.Backspace -> {
                // Optical nudge +0.02s right to balance left pointed nose
                val ox = cx + s * 0.02f
                val w = s * 0.82f
                val h = s * 0.56f
                val left = ox - w / 2f
                val top = cy - h / 2f
                val tip = w * 0.30f
                val path = AndroidPath().apply {
                    moveTo(left, cy)
                    lineTo(left + tip, top)
                    lineTo(left + w, top)
                    lineTo(left + w, top + h)
                    lineTo(left + tip, top + h)
                    close()
                }
                canvas.drawPath(path, strokePaint)

                val xCx = left + tip + (w - tip) * 0.48f
                val xr = h * 0.23f
                canvas.drawLine(xCx - xr, cy - xr, xCx + xr, cy + xr, strokePaint)
                canvas.drawLine(xCx + xr, cy - xr, xCx - xr, cy + xr, strokePaint)
            }

            DockButtonKind.Enter -> {
                val xR = cx + s * 0.32f
                val xL = cx - s * 0.32f
                val yT = cy - s * 0.26f
                val yB = cy + s * 0.13f
                val hd = s * 0.18f
                val stem = AndroidPath().apply {
                    moveTo(xR, yT)
                    lineTo(xR, yB)
                    lineTo(xL, yB)
                }
                canvas.drawPath(stem, strokePaint)
                val head = AndroidPath().apply {
                    moveTo(xL + hd, yB - hd)
                    lineTo(xL, yB)
                    lineTo(xL + hd, yB + hd)
                }
                canvas.drawPath(head, strokePaint)
            }

            DockButtonKind.Undo -> {
                val w = s * 0.70f
                val h = s * 0.52f
                val left = cx - w / 2f
                val top = cy - h * 0.42f
                canvas.drawArc(
                    AndroidRectF(left, top, left + w, top + h),
                    200f,
                    175f,
                    false,
                    strokePaint,
                )
                val hd = s * 0.17f
                val ax = left + s * 0.03f
                val ay = top + h * 0.28f
                val arrow = AndroidPath().apply {
                    moveTo(ax, ay - hd)
                    lineTo(ax, ay)
                    lineTo(ax + hd, ay)
                }
                canvas.drawPath(arrow, strokePaint)
            }

            DockButtonKind.Edit -> {
                // Crisp angled pencil matching Windows Desktop GlyphRenderer
                val r = s * 0.36f
                canvas.drawLine(cx - r * 0.55f, cy + r * 0.55f, cx + r * 0.65f, cy - r * 0.65f, strokePaint)
                canvas.drawLine(cx - r * 0.15f, cy + r * 0.85f, cx + r * 0.95f, cy - r * 0.25f, strokePaint)
                canvas.drawLine(cx + r * 0.65f, cy - r * 0.65f, cx + r * 0.95f, cy - r * 0.25f, strokePaint)
                canvas.drawLine(cx - r * 0.55f, cy + r * 0.55f, cx - r * 0.82f, cy + r * 0.92f, strokePaint)
                canvas.drawLine(cx - r * 0.15f, cy + r * 0.85f, cx - r * 0.82f, cy + r * 0.92f, strokePaint)
            }

            DockButtonKind.Settings -> {
                val dot = max(2.2f, s * 0.20f)
                val step = s * 0.36f
                for (i in -1..1) {
                    canvas.drawCircle(cx + i * step, cy, dot / 2f, fillPaint)
                }
            }

            DockButtonKind.Collapse -> {
                drawChevronOnCanvas(canvas, box, color, strokeWidth, pointRight, strokePaint)
            }
        }
    }

    fun drawChevronOnCanvas(
        canvas: AndroidCanvas,
        box: AndroidRectF,
        color: Int,
        strokeWidth: Float,
        pointRight: Boolean,
        strokePaint: AndroidPaint,
    ) {
        val cx = box.centerX()
        val cy = box.centerY()
        val s = min(box.width(), box.height())
        val dx = s * 0.18f
        val dy = s * 0.30f
        val dir = if (pointRight) 1f else -1f

        strokePaint.color = color
        strokePaint.strokeWidth = strokeWidth
        strokePaint.style = AndroidPaint.Style.STROKE
        strokePaint.strokeCap = AndroidPaint.Cap.ROUND
        strokePaint.strokeJoin = AndroidPaint.Join.ROUND

        val path = AndroidPath().apply {
            moveTo(cx - dir * dx, cy - dy)
            lineTo(cx + dir * dx, cy)
            lineTo(cx - dir * dx, cy + dy)
        }
        canvas.drawPath(path, strokePaint)
    }

    fun DrawScope.drawComposeGlyph(
        kind: DockButtonKind,
        tint: Color,
        strokeWidthPx: Float,
        dictationState: DictationState = DictationState.Idle,
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val s = min(size.width, size.height)
        val stroke = Stroke(width = strokeWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)

        when (kind) {
            DockButtonKind.Voice -> {
                when (dictationState) {
                    DictationState.Recording -> {
                        val sq = s * 0.44f
                        val rad = sq * 0.28f
                        drawRoundRect(
                            color = tint,
                            topLeft = Offset(cx - sq / 2f, cy - sq / 2f),
                            size = Size(sq, sq),
                            cornerRadius = CornerRadius(rad, rad),
                        )
                    }
                    DictationState.Processing -> {
                        val dot = s * 0.16f
                        val span = s * 0.30f
                        for (i in -1..1) {
                            drawCircle(color = tint, radius = dot / 2f, center = Offset(cx + i * span, cy))
                        }
                    }
                    DictationState.Idle -> {
                        val mw = s * 0.32f
                        val mh = s * 0.48f
                        val topY = cy - s * 0.40f
                        drawRoundRect(
                            color = tint,
                            topLeft = Offset(cx - mw / 2f, topY),
                            size = Size(mw, mh),
                            cornerRadius = CornerRadius(mw / 2f, mw / 2f),
                            style = stroke,
                        )
                        val aw = s * 0.62f
                        val ah = s * 0.46f
                        drawArc(
                            color = tint,
                            startAngle = 8f,
                            sweepAngle = 164f,
                            useCenter = false,
                            topLeft = Offset(cx - aw / 2f, cy - s * 0.18f),
                            size = Size(aw, ah),
                            style = stroke,
                        )
                        drawLine(tint, Offset(cx, cy + s * 0.28f), Offset(cx, cy + s * 0.43f), strokeWidthPx, StrokeCap.Round)
                        drawLine(tint, Offset(cx - s * 0.19f, cy + s * 0.43f), Offset(cx + s * 0.19f, cy + s * 0.43f), strokeWidthPx, StrokeCap.Round)
                    }
                }
            }

            DockButtonKind.Backspace -> {
                val ox = cx + s * 0.02f
                val w = s * 0.82f
                val h = s * 0.56f
                val left = ox - w / 2f
                val top = cy - h / 2f
                val tip = w * 0.30f
                val path = Path().apply {
                    moveTo(left, cy)
                    lineTo(left + tip, top)
                    lineTo(left + w, top)
                    lineTo(left + w, top + h)
                    lineTo(left + tip, top + h)
                    close()
                }
                drawPath(path, tint, style = stroke)
                val xCx = left + tip + (w - tip) * 0.48f
                val xr = h * 0.23f
                drawLine(tint, Offset(xCx - xr, cy - xr), Offset(xCx + xr, cy + xr), strokeWidthPx, StrokeCap.Round)
                drawLine(tint, Offset(xCx + xr, cy - xr), Offset(xCx - xr, cy + xr), strokeWidthPx, StrokeCap.Round)
            }

            DockButtonKind.Enter -> {
                val xR = cx + s * 0.32f
                val xL = cx - s * 0.32f
                val yT = cy - s * 0.26f
                val yB = cy + s * 0.13f
                val hd = s * 0.18f
                val stem = Path().apply {
                    moveTo(xR, yT)
                    lineTo(xR, yB)
                    lineTo(xL, yB)
                }
                drawPath(stem, tint, style = stroke)
                val head = Path().apply {
                    moveTo(xL + hd, yB - hd)
                    lineTo(xL, yB)
                    lineTo(xL + hd, yB + hd)
                }
                drawPath(head, tint, style = stroke)
            }

            DockButtonKind.Undo -> {
                val w = s * 0.70f
                val h = s * 0.52f
                val left = cx - w / 2f
                val top = cy - h * 0.42f
                drawArc(
                    color = tint,
                    startAngle = 200f,
                    sweepAngle = 175f,
                    useCenter = false,
                    topLeft = Offset(left, top),
                    size = Size(w, h),
                    style = stroke,
                )
                val hd = s * 0.17f
                val ax = left + s * 0.03f
                val ay = top + h * 0.28f
                val arrow = Path().apply {
                    moveTo(ax, ay - hd)
                    lineTo(ax, ay)
                    lineTo(ax + hd, ay)
                }
                drawPath(arrow, tint, style = stroke)
            }

            DockButtonKind.Edit -> {
                val r = s * 0.36f
                drawLine(tint, Offset(cx - r * 0.55f, cy + r * 0.55f), Offset(cx + r * 0.65f, cy - r * 0.65f), strokeWidthPx, StrokeCap.Round)
                drawLine(tint, Offset(cx - r * 0.15f, cy + r * 0.85f), Offset(cx + r * 0.95f, cy - r * 0.25f), strokeWidthPx, StrokeCap.Round)
                drawLine(tint, Offset(cx + r * 0.65f, cy - r * 0.65f), Offset(cx + r * 0.95f, cy - r * 0.25f), strokeWidthPx, StrokeCap.Round)
                drawLine(tint, Offset(cx - r * 0.55f, cy + r * 0.55f), Offset(cx - r * 0.82f, cy + r * 0.92f), strokeWidthPx, StrokeCap.Round)
                drawLine(tint, Offset(cx - r * 0.15f, cy + r * 0.85f), Offset(cx - r * 0.82f, cy + r * 0.92f), strokeWidthPx, StrokeCap.Round)
            }

            DockButtonKind.Settings -> {
                val dot = max(2.2f, s * 0.20f)
                val step = s * 0.36f
                for (i in -1..1) {
                    drawCircle(color = tint, radius = dot / 2f, center = Offset(cx + i * step, cy))
                }
            }

            DockButtonKind.Collapse -> {
                val dx = s * 0.18f
                val dy = s * 0.30f
                val path = Path().apply {
                    moveTo(cx - dx, cy - dy)
                    lineTo(cx + dx, cy)
                    lineTo(cx - dx, cy + dy)
                }
                drawPath(path, tint, style = stroke)
            }
        }
    }
}

@Composable
fun DockGlyphIcon(
    kind: DockButtonKind,
    tint: Color,
    modifier: Modifier = Modifier,
    strokeDp: Dp = 1.6.dp,
    dictationState: DictationState = DictationState.Idle,
) {
    Canvas(modifier = modifier) {
        with(DockGlyphs) {
            drawComposeGlyph(
                kind = kind,
                tint = tint,
                strokeWidthPx = strokeDp.toPx(),
                dictationState = dictationState,
            )
        }
    }
}

/**
 * OpenLess Dock brand mark matching the Desktop & Android launcher icon:
 * precision open graphite ring + vertical matte-graphite mini-dock capsule with live status orb.
 */
@Composable
fun OpenLessDockBrandMark(
    orbColor: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val s = min(size.width, size.height)
        val cx = s * 0.44f
        val cy = s * 0.50f
        val rMid = s * 0.30f
        val ringStroke = s * 0.095f

        drawArc(
            color = Color(0xFF1D2330),
            startAngle = 52f,
            sweepAngle = 256f,
            useCenter = false,
            topLeft = Offset(cx - rMid, cy - rMid),
            size = Size(rMid * 2f, rMid * 2f),
            style = Stroke(width = ringStroke, cap = StrokeCap.Butt),
        )

        val pw = s * 0.21f
        val ph = s * 0.52f
        val px = s * 0.77f - pw / 2f
        val py = cy - ph / 2f
        drawRoundRect(
            color = Color(0xFF1C222E),
            topLeft = Offset(px, py),
            size = Size(pw, ph),
            cornerRadius = CornerRadius(pw / 2f, pw / 2f),
        )

        val dcx = px + pw / 2f
        val orbR = pw * 0.345f
        val topY = py + pw * 0.50f
        drawCircle(color = orbColor, radius = orbR, center = Offset(dcx, topY))

        val dotR = pw * 0.145f
        drawCircle(color = Color(0xFFEBF0F8), radius = dotR, center = Offset(dcx, cy + ph * 0.085f))
        drawCircle(color = Color(0xFF9CA8BA), radius = dotR, center = Offset(dcx, py + ph - pw * 0.43f))
    }
}
