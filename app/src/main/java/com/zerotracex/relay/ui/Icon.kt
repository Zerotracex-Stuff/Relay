package com.zerotracex.relay.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** One hand-drawn line set for the whole app, so every icon shares weight and corners. */
enum class RelayIcon {
    Home, Sites, Settings, Add, Delete, Lock, Refresh, Copy, Open, Share, Receive, Stop, Play,
    Back, Check, Close, Info, Server, ChevronRight, Clock,
}

@Composable
fun LineIcon(
    icon: RelayIcon,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 20.dp,
    strokeWidth: Dp = 1.6.dp,
) {
    Canvas(modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val sw = strokeWidth.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)

        fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
            drawLine(tint, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), strokeWidth = sw, cap = StrokeCap.Round)
        }

        fun path(block: Path.() -> Unit) {
            val p = Path().apply(block)
            drawPath(p, tint, style = stroke)
        }

        fun dot(cx: Float, cy: Float, r: Float) {
            drawCircle(tint, r * u, Offset(cx * u, cy * u))
        }

        fun ring(cx: Float, cy: Float, r: Float) {
            drawCircle(tint, r * u, Offset(cx * u, cy * u), style = stroke)
        }

        when (icon) {
            RelayIcon.Home -> path {
                moveTo(4f * u, 11f * u); lineTo(12f * u, 4.5f * u); lineTo(20f * u, 11f * u)
                lineTo(20f * u, 19.5f * u); lineTo(14.5f * u, 19.5f * u); lineTo(14.5f * u, 14f * u)
                lineTo(9.5f * u, 14f * u); lineTo(9.5f * u, 19.5f * u); lineTo(4f * u, 19.5f * u); close()
            }
            RelayIcon.Sites -> {
                line(4.5f, 7f, 19.5f, 7f)
                line(4.5f, 12f, 19.5f, 12f)
                line(4.5f, 17f, 13.5f, 17f)
            }
            RelayIcon.Settings -> {
                line(4.5f, 7f, 19.5f, 7f); line(9f, 5f, 9f, 9f)
                line(4.5f, 12f, 19.5f, 12f); line(15f, 10f, 15f, 14f)
                line(4.5f, 17f, 19.5f, 17f); line(7f, 15f, 7f, 19f)
            }
            RelayIcon.Add -> {
                line(12f, 5f, 12f, 19f)
                line(5f, 12f, 19f, 12f)
            }
            RelayIcon.Delete -> {
                line(4.5f, 7f, 19.5f, 7f)
                path { moveTo(9.5f * u, 7f * u); lineTo(9.5f * u, 5f * u); lineTo(14.5f * u, 5f * u); lineTo(14.5f * u, 7f * u) }
                path { moveTo(6.5f * u, 7f * u); lineTo(7.5f * u, 19.5f * u); lineTo(16.5f * u, 19.5f * u); lineTo(17.5f * u, 7f * u) }
                line(10.5f, 10.5f, 10.5f, 16f)
                line(13.5f, 10.5f, 13.5f, 16f)
            }
            RelayIcon.Lock -> {
                path {
                    moveTo(6f * u, 11f * u); lineTo(18f * u, 11f * u); lineTo(18f * u, 19.5f * u)
                    lineTo(6f * u, 19.5f * u); close()
                }
                path {
                    moveTo(8.5f * u, 11f * u); lineTo(8.5f * u, 8.2f * u)
                    cubicTo(8.5f * u, 6f * u, 10f * u, 4.5f * u, 12f * u, 4.5f * u)
                    cubicTo(14f * u, 4.5f * u, 15.5f * u, 6f * u, 15.5f * u, 8.2f * u)
                    lineTo(15.5f * u, 11f * u)
                }
                dot(12f, 15f, 1.1f)
            }
            RelayIcon.Refresh -> {
                drawArc(
                    color = tint,
                    startAngle = -65f,
                    sweepAngle = 290f,
                    useCenter = false,
                    topLeft = Offset(5f * u, 5f * u),
                    size = Size(14f * u, 14f * u),
                    style = stroke,
                )
                path {
                    moveTo(17.9f * u, 4.2f * u); lineTo(17.1f * u, 7.6f * u); lineTo(13.7f * u, 7.1f * u)
                }
            }
            RelayIcon.Copy -> {
                path {
                    moveTo(9f * u, 9f * u); lineTo(18.5f * u, 9f * u); lineTo(18.5f * u, 19f * u)
                    lineTo(9f * u, 19f * u); close()
                }
                path {
                    moveTo(5.5f * u, 15f * u); lineTo(5.5f * u, 5f * u); lineTo(15f * u, 5f * u)
                }
            }
            RelayIcon.Open -> {
                path {
                    moveTo(13f * u, 5f * u); lineTo(19f * u, 5f * u); lineTo(19f * u, 11f * u)
                }
                line(19f, 5f, 11.5f, 12.5f)
                path {
                    moveTo(18f * u, 14f * u); lineTo(18f * u, 18.5f * u); lineTo(5.5f * u, 18.5f * u)
                    lineTo(5.5f * u, 6f * u); lineTo(10f * u, 6f * u)
                }
            }
            RelayIcon.Share -> {
                ring(6.5f, 12f, 2.2f)
                ring(17.5f, 6f, 2.2f)
                ring(17.5f, 18f, 2.2f)
                line(8.5f, 10.9f, 15.6f, 7f)
                line(8.5f, 13.1f, 15.6f, 17f)
            }
            RelayIcon.Receive -> {
                line(12f, 4f, 12f, 15f)
                path { moveTo(7.5f * u, 10.8f * u); lineTo(12f * u, 15.3f * u); lineTo(16.5f * u, 10.8f * u) }
                path { moveTo(4.5f * u, 15.5f * u); lineTo(4.5f * u, 19.5f * u); lineTo(19.5f * u, 19.5f * u); lineTo(19.5f * u, 15.5f * u) }
            }
            RelayIcon.Stop -> path {
                moveTo(7f * u, 7f * u); lineTo(17f * u, 7f * u); lineTo(17f * u, 17f * u)
                lineTo(7f * u, 17f * u); close()
            }
            RelayIcon.Play -> path {
                moveTo(8f * u, 5.4f * u); lineTo(18.8f * u, 12f * u); lineTo(8f * u, 18.6f * u); close()
            }
            RelayIcon.Back -> path {
                moveTo(14.5f * u, 5.5f * u); lineTo(8f * u, 12f * u); lineTo(14.5f * u, 18.5f * u)
            }
            RelayIcon.Check -> path {
                moveTo(5f * u, 12.5f * u); lineTo(10f * u, 17.5f * u); lineTo(19f * u, 7f * u)
            }
            RelayIcon.Close -> {
                line(6f, 6f, 18f, 18f)
                line(18f, 6f, 6f, 18f)
            }
            RelayIcon.Info -> {
                ring(12f, 12f, 8.5f)
                line(12f, 11.2f, 12f, 16f)
                dot(12f, 8.2f, 1f)
            }
            RelayIcon.Server -> {
                line(4f, 7.5f, 16.5f, 7.5f)
                line(4f, 12f, 12.5f, 12f)
                line(4f, 16.5f, 8.5f, 16.5f)
                dot(18f, 16.5f, 2.4f)
            }
            RelayIcon.ChevronRight -> path {
                moveTo(9.5f * u, 5.5f * u); lineTo(16f * u, 12f * u); lineTo(9.5f * u, 18.5f * u)
            }
            RelayIcon.Clock -> {
                ring(12f, 12f, 8.5f)
                path { moveTo(12f * u, 7.5f * u); lineTo(12f * u, 12f * u); lineTo(15.5f * u, 14f * u) }
            }
        }
    }
}
