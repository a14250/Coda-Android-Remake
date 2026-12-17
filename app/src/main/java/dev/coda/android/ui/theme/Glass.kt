package dev.coda.android.ui.theme

import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.drawscope.translate

/** 玻璃质感：磨砂（默认）/ 通透 / 实色。 */
enum class GlassMode(val key: String, val label: String) {
    Frosted("frosted", "磨砂"),
    Clear("clear", "通透"),
    Solid("solid", "实色");

    companion object {
        fun of(key: String): GlassMode = entries.firstOrNull { it.key == key } ?: Frosted
    }
}

/**
 * 全局玻璃参数，由设置页驱动，所有 codaGlass* 调用点共用。
 *
 * [alphaPercent] 30–100，[blurDp] 0–60。模糊是每帧实时对"页面内容的图层"做的
 * （GPU RenderEffect），所以滚动时玻璃里的底色会跟着动，而不是一张静态渐变。
 */
data class GlassStyle(
    val mode: GlassMode = GlassMode.Frosted,
    val alphaPercent: Int = 62,
    val blurDp: Int = 26,
) {
    private val alpha: Float get() = (alphaPercent / 100f).coerceIn(0.30f, 1f)

    fun tintAlpha(strong: Boolean): Float {
        val base = when (mode) {
            GlassMode.Solid -> 0.88f + alpha * 0.12f
            GlassMode.Clear -> alpha * 0.42f
            GlassMode.Frosted -> alpha
        }
        return (base * if (strong) 1.06f else 0.92f).coerceIn(0.14f, 0.98f)
    }

    fun effectiveBlur(): Float = when (mode) {
        GlassMode.Solid -> 0f
        GlassMode.Clear -> blurDp * 0.72f
        GlassMode.Frosted -> blurDp.toFloat()
    }

    /** 实色模式不要高光，避免"又糊又亮"的脏观感。 */
    val highlight: Float get() = if (mode == GlassMode.Solid) 0.35f else 1f
}

val LocalGlassStyle = compositionLocalOf { GlassStyle() }

/**
 * 页面内容的实时图层。玻璃在上面按自身位置裁一块出来做模糊，
 * 所以不需要把内容复制成 Bitmap，滚动/切页时天然跟手。
 */
class GlassBackdrop {
    var layer: GraphicsLayer? = null
    var originInRoot: Offset = Offset.Zero
}

val LocalGlassBackdrop = staticCompositionLocalOf<GlassBackdrop?> { null }

/**
 * 液态玻璃材质。
 *
 * 分层（自下而上）：
 *  1. 实时模糊的页面内容（GPU RenderEffect，每帧重算）；
 *  2. 底色：按设置的不透明度上色，磨砂/通透/实色三种配方；
 *  3. 顶部高光弧 + 左上斜向反光：让平面有厚度和"流动"感；
 *  4. 1dp 渐变白描边：玻璃边缘的亮线；
 *  5. 阴影：浮起但不脏。
 */
@Composable
fun Modifier.codaGlass(
    palette: CodaPalette,
    shape: Shape = RoundedCornerShape(22.dp),
    strong: Boolean = false,
    tint: Color? = null,
    elevated: Boolean = false,
): Modifier {
    val style = LocalGlassStyle.current
    val backdrop = LocalGlassBackdrop.current
    val base = tint ?: palette.card
    val shadow = if (elevated) 26.dp else 10.dp
    val blurPx = style.effectiveBlur()
    val tintAlpha = style.tintAlpha(strong)
    val hi = style.highlight

    var selfInRoot by remember { mutableStateOf(Offset.Zero) }

    var m = this
        .shadow(
            elevation = shadow,
            shape = shape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = 0.45f),
            spotColor = Color.Black.copy(alpha = 0.55f),
        )
        .clip(shape)
        .onGloballyPositioned { selfInRoot = it.positionInRoot() }

    m = if (backdrop?.layer != null && blurPx > 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        m.drawWithContent {
            // 1. 实时背景：把内容图层平移到自己位置，模糊后裁进玻璃形状
            val layer = backdrop.layer
            if (layer != null) {
                val prev = layer.renderEffect
                layer.renderEffect = BlurEffect(
                    blurPx * density, blurPx * density, TileMode.Clamp,
                )
                translate(
                    -(selfInRoot.x - backdrop.originInRoot.x),
                    -(selfInRoot.y - backdrop.originInRoot.y),
                ) {
                    drawLayer(layer)
                }
                layer.renderEffect = prev
            }
            // 2. 底色
            drawRect(base.copy(alpha = tintAlpha))
            // 3. 高光
            val w = size.width
            val h = size.height
            val arc = (if (strong) 0.34f else 0.24f) * hi
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = arc * 0.55f),
                    0.5f to Color.White.copy(alpha = arc * 0.10f),
                    1f to Color.Transparent,
                    startY = 0f,
                    endY = h * 0.42f,
                ),
                size = Size(w, h * 0.42f),
            )
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(Color.White.copy(alpha = 0.08f * hi), Color.Transparent),
                    start = Offset(0f, 0f),
                    end = Offset(w * 0.55f, h * 0.75f),
                ),
                size = Size(w, h),
            )
            drawContent()
        }
    } else {
        // 低版本 / 关闭模糊：保留静态层次，观感不塌
        m.background(
            Brush.verticalGradient(
                0f to base.copy(alpha = (tintAlpha * 1.10f).coerceAtMost(0.98f)),
                0.55f to base.copy(alpha = tintAlpha),
                1f to palette.elevated.copy(alpha = (tintAlpha * 0.82f).coerceAtLeast(0.12f)),
            )
        ).drawWithContent {
            val w = size.width
            val h = size.height
            val arc = (if (strong) 0.34f else 0.24f) * hi
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = arc * 0.55f),
                    0.5f to Color.White.copy(alpha = arc * 0.10f),
                    1f to Color.Transparent,
                    startY = 0f,
                    endY = h * 0.42f,
                ),
                size = Size(w, h * 0.42f),
            )
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(Color.White.copy(alpha = 0.08f * hi), Color.Transparent),
                    start = Offset(0f, 0f),
                    end = Offset(w * 0.55f, h * 0.75f),
                ),
                size = Size(w, h),
            )
            drawContent()
        }
    }

    return m.border(
        width = 1.dp,
        brush = Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = (if (strong) 0.50f else 0.32f) * hi),
                Color.White.copy(alpha = 0.08f),
                Color.White.copy(alpha = 0.16f * hi),
            )
        ),
        shape = shape,
    )
}

/** 玻璃胶囊底栏 / 迷你条专用：更强的边缘与浮起感。 */
@Composable
fun Modifier.codaGlassBar(
    palette: CodaPalette,
    shape: Shape = RoundedCornerShape(32.dp),
): Modifier = codaGlass(palette, shape, strong = true, elevated = true)

/**
 * 让页面内容可被玻璃实时采样：套在内容外层。
 * 每帧把内容录进 GraphicsLayer（内容本身照常画一次，玻璃再画一次模糊版）。
 */
fun Modifier.glassBackdropSource(backdrop: GlassBackdrop, layer: GraphicsLayer): Modifier =
    this.drawWithContent {
        val w = size.width.toInt()
        val h = size.height.toInt()
        if (w > 0 && h > 0) {
            layer.record(this, this.layoutDirection, IntSize(w, h)) {
                this@drawWithContent.drawContent()
            }
            backdrop.layer = layer
            backdrop.originInRoot = Offset.Zero
        }
        drawLayer(layer)
    }
