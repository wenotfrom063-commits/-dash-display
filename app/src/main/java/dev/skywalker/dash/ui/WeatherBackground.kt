package dev.skywalker.dash.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import dev.skywalker.dash.Sky
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

private fun c(hex: Long) = Color(hex)

private fun gradientFor(sky: Sky, isDay: Boolean): List<Color> = when (sky) {
    Sky.CLEAR -> if (isDay) listOf(c(0xFF1E6FD9), c(0xFF7EC8F8)) else listOf(c(0xFF050B1F), c(0xFF1B2A4E))
    Sky.PARTLY -> if (isDay) listOf(c(0xFF3A7BD5), c(0xFFA7C7E7)) else listOf(c(0xFF0B1430), c(0xFF2A3655))
    Sky.CLOUDY -> if (isDay) listOf(c(0xFF59677A), c(0xFF9AA6B4)) else listOf(c(0xFF1A1F29), c(0xFF353C48))
    Sky.FOG -> if (isDay) listOf(c(0xFF7D8894), c(0xFFBFC7CE)) else listOf(c(0xFF2A2F36), c(0xFF4A525C))
    Sky.RAIN -> if (isDay) listOf(c(0xFF2F3E50), c(0xFF5C6F82)) else listOf(c(0xFF0E1520), c(0xFF26313F))
    Sky.STORM -> listOf(c(0xFF141826), c(0xFF33384D))
}

private class Particles {
    private val r = Random(42)
    val stars = List(90) { floatArrayOf(r.nextFloat(), r.nextFloat() * 0.75f, r.nextFloat() * 6.28f, 0.5f + r.nextFloat() * 1.5f) }
    val drops = List(220) { floatArrayOf(r.nextFloat(), r.nextFloat(), 0.6f + r.nextFloat() * 0.6f) }
    val clouds = List(7) { floatArrayOf(r.nextFloat() * 1.4f, 0.05f + r.nextFloat() * 0.45f, 0.6f + r.nextFloat() * 0.8f, 0.008f + r.nextFloat() * 0.012f) }
}

/** Animated sky that follows the current weather. Redraws ~25 times a second. */
@Composable
fun WeatherBackground(sky: Sky, isDay: Boolean, modifier: Modifier = Modifier) {
    val p = remember { Particles() }
    val t by produceState(0f) {
        val start = System.nanoTime()
        while (true) {
            value = (System.nanoTime() - start) / 1e9f
            delay(40)
        }
    }
    Canvas(modifier) {
        drawRect(Brush.verticalGradient(gradientFor(sky, isDay)))
        val w = size.width
        val h = size.height

        if ((sky == Sky.CLEAR || sky == Sky.PARTLY) && isDay) drawSun(t, w, h)
        if ((sky == Sky.CLEAR || sky == Sky.PARTLY) && !isDay) {
            for (s in p.stars) {
                val a = 0.25f + 0.75f * abs(sin(t * s[3] + s[2]))
                drawCircle(Color.White.copy(alpha = a * 0.9f), radius = 1.6f + s[3], center = Offset(s[0] * w, s[1] * h))
            }
            drawCircle(c(0xFFF4F1E1), radius = h * 0.07f, center = Offset(w * 0.535f, h * 0.15f))
            drawCircle(gradientFor(sky, isDay)[0], radius = h * 0.065f, center = Offset(w * 0.55f, h * 0.135f))
        }

        val cloudCount = when (sky) {
            Sky.PARTLY -> 3
            Sky.CLOUDY, Sky.RAIN, Sky.STORM -> 7
            else -> 0
        }
        val cloudColor = when {
            sky == Sky.STORM -> c(0xFF4A5066)
            sky == Sky.RAIN -> c(0xFF6B7889)
            isDay -> Color.White
            else -> c(0xFF8C95A6)
        }
        for (i in 0 until cloudCount) {
            val cl = p.clouds[i]
            val x = ((cl[0] + t * cl[3]) % 1.4f - 0.2f) * w
            drawCloud(Offset(x, cl[1] * h), h * 0.09f * cl[2], cloudColor.copy(alpha = if (isDay) 0.55f else 0.35f))
        }

        if (sky == Sky.FOG) {
            for (i in 0 until 5) {
                val y = h * (0.2f + i * 0.17f) + sin(t * 0.3f + i) * h * 0.02f
                drawRect(
                    Color.White.copy(alpha = 0.10f),
                    topLeft = Offset(0f, y),
                    size = Size(w, h * 0.09f),
                )
            }
        }

        if (sky == Sky.RAIN || sky == Sky.STORM) {
            val n = if (sky == Sky.STORM) 220 else 140
            val len = h * 0.045f
            for (i in 0 until n) {
                val d = p.drops[i]
                val y = ((d[1] + t * 0.55f * d[2]) % 1.1f - 0.05f) * h
                val x = d[0] * w - (y / h) * w * 0.03f
                drawLine(
                    Color.White.copy(alpha = 0.28f),
                    start = Offset(x, y),
                    end = Offset(x - len * 0.15f, y + len * d[2]),
                    strokeWidth = 2f,
                    cap = StrokeCap.Round,
                )
            }
        }

        if (sky == Sky.STORM) {
            val phase = t % 9f
            val flash = when {
                phase < 0.08f -> 0.45f
                phase in 0.18f..0.26f -> 0.25f
                else -> 0f
            }
            if (flash > 0f) drawRect(Color.White.copy(alpha = flash))
        }

        // Soft darkening at the bottom so text stays readable.
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.35f))))
    }
}

private fun DrawScope.drawSun(t: Float, w: Float, h: Float) {
    val center = Offset(w * 0.535f, h * 0.15f)
    val pulse = 1f + 0.04f * sin(t * 0.8f)
    drawCircle(
        Brush.radialGradient(
            listOf(c(0x66FFE9A8), Color.Transparent),
            center = center,
            radius = h * 0.35f * pulse,
        ),
        radius = h * 0.35f * pulse,
        center = center,
    )
    drawCircle(c(0xFFFFE27A), radius = h * 0.075f, center = center)
}

private fun DrawScope.drawCloud(origin: Offset, r: Float, color: Color) {
    drawCircle(color, r, Offset(origin.x, origin.y + r * 0.3f))
    drawCircle(color, r * 1.3f, Offset(origin.x + r * 1.1f, origin.y))
    drawCircle(color, r * 1.05f, Offset(origin.x + r * 2.3f, origin.y + r * 0.25f))
    drawCircle(color, r * 0.85f, Offset(origin.x + r * 3.2f, origin.y + r * 0.45f))
}
