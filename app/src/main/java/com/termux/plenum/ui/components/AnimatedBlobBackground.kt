package com.termux.plenum.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.termux.plenum.R
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

@Composable
fun AnimatedBlobBackground(
    modifier: Modifier = Modifier,
    blurRadius: Float = 40f,
    centerAlpha: Float = 0.10f,
    quarterAlpha: Float = 0.05f,
    edgeAlpha: Float = 0.0f,
    dark: Boolean = true,
    blurEnabled: Boolean = true,
    motionEnabled: Boolean = true
) {
    val context = LocalContext.current
    val frontBitmap: ImageBitmap = remember {
        BitmapFactory.decodeResource(context.resources, R.drawable.plenum_backdrop_front).asImageBitmap()
    }
    val backBitmap: ImageBitmap = remember {
        BitmapFactory.decodeResource(context.resources, R.drawable.plenum_backdrop_back).asImageBitmap()
    }
    val cs = MaterialTheme.colorScheme
    val overlayColor = if (dark) cs.primaryContainer else cs.background

    val glowFilter = remember {
        val s = 1.6f; val t = 1f - s
        val rw = 0.3086f; val gw = 0.6094f; val bw = 0.0820f
        ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(floatArrayOf(
            t * rw + s, t * gw,      t * bw,      0f, 0f,
            t * rw,      t * gw + s, t * bw,      0f, 0f,
            t * rw,      t * gw,      t * bw + s, 0f, 0f,
            0f,          0f,          0f,          1f, 0f,
        )))
    }

    val backSpec = remember {
        val rng = Random(System.nanoTime())
        DriftSpec(
            centerXFrac = rng.nextFloat() * 0.3f + 0.35f,
            centerYFrac = rng.nextFloat() * 0.2f + 0.4f,
            sizeDp = rng.nextFloat() * 64f + 512f,
            xAmp = rng.nextFloat() * 0.015f + 0.008f,
            yAmp = rng.nextFloat() * 0.015f + 0.008f,
            xPeriodSec = rng.nextFloat() * 32f + 36f,
            yPeriodSec = rng.nextFloat() * 32f + 28f,
        )
    }
    val frontSpec = remember {
        val rng = Random(System.nanoTime() + 42)
        val maxAmp = (backSpec.sizeDp - 120f) / 2f / backSpec.sizeDp
        DriftSpec(
            centerXFrac = backSpec.centerXFrac,
            centerYFrac = backSpec.centerYFrac,
            sizeDp = backSpec.sizeDp * 0.77f,
            xAmp = maxAmp.coerceAtMost(0.03f),
            yAmp = maxAmp.coerceAtMost(0.03f),
            xPeriodSec = rng.nextFloat() * 12f + 10f,
            yPeriodSec = rng.nextFloat() * 12f + 14f,
        )
    }

    var timeSec by remember { mutableStateOf(0.0) }

    LaunchedEffect(motionEnabled) {
        if (!motionEnabled) return@LaunchedEffect
        val startNanos = System.nanoTime()
        while (true) {
            timeSec = (System.nanoTime() - startNanos) / 1_000_000_000.0
            delay(111L)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .then(if (blurEnabled) Modifier.blur(radius = blurRadius.dp) else Modifier)
        ) {
            val w = size.width
            val h = size.height
            val t = timeSec
            val d = density

            val backXFrac = backSpec.centerXFrac + backSpec.xAmp * sin(t / backSpec.xPeriodSec * 2.0 * PI).toFloat()
            val backYFrac = backSpec.centerYFrac + backSpec.yAmp * cos(t / backSpec.yPeriodSec * 2.0 * PI).toFloat()
            val backCX = w * backXFrac
            val backCY = h * backYFrac
            val backSizePx = backSpec.sizeDp * d
            val backHalf = backSizePx / 2f

            val frontXFrac = frontSpec.centerXFrac + frontSpec.xAmp * sin(t / frontSpec.xPeriodSec * 2.0 * PI + 0.7).toFloat()
            val frontYFrac = frontSpec.centerYFrac + frontSpec.yAmp * cos(t / frontSpec.yPeriodSec * 2.0 * PI + 0.7).toFloat()
            val frontCX = w * frontXFrac
            val frontCY = h * frontYFrac
            val frontSizePx = frontSpec.sizeDp * d
            val frontHalf = frontSizePx / 2f

            val imgAlpha = maxOf(quarterAlpha, 0.30f)
            drawImage(
                image = backBitmap,
                dstOffset = IntOffset((backCX - backHalf).roundToInt(), (backCY - backHalf).roundToInt()),
                dstSize = IntSize(backSizePx.roundToInt(), backSizePx.roundToInt()),
                alpha = imgAlpha,
                colorFilter = glowFilter
            )
            drawImage(
                image = frontBitmap,
                dstOffset = IntOffset((frontCX - frontHalf).roundToInt(), (frontCY - frontHalf).roundToInt()),
                dstSize = IntSize(frontSizePx.roundToInt(), frontSizePx.roundToInt()),
                alpha = imgAlpha * 1.5f,
                colorFilter = glowFilter
            )
        }

        Canvas(modifier = Modifier.fillMaxSize().alpha(0.0f)) {
            drawRect(
                brush = Brush.linearGradient(
                    0.0f to overlayColor.copy(alpha = 0.6f),
                    0.5f to overlayColor.copy(alpha = 0.3f),
                    1.0f to overlayColor.copy(alpha = 0.6f),
                    start = Offset(0f, 0f),
                    end = Offset(size.width, size.height),
                )
            )
            drawRect(
                brush = Brush.linearGradient(
                    0.0f to Color.Transparent,
                    1.0f to overlayColor.copy(alpha = 0.2f),
                    start = Offset(0f, size.height),
                    end = Offset(size.width, 0f),
                )
            )
        }
    }
}

private data class DriftSpec(
    val centerXFrac: Float,
    val centerYFrac: Float,
    val sizeDp: Float,
    val xAmp: Float,
    val yAmp: Float,
    val xPeriodSec: Float,
    val yPeriodSec: Float,
)
