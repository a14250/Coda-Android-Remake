package dev.coda.android.ui

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 封面取色：对应 Coda 正在播放页「从专辑封面取色作为背景」的行为。
 *
 * macOS/iOS 上是对封面做色彩聚类（CoreImage），Android 用 Palette 取主色，
 * 并压低亮度、去掉过饱和，保证白色歌词永远可读——这是 Apple 那套「材质不能牺牲可读性」的底线。
 */
@Composable
fun rememberCoverColor(url: String?): Color {
    val context = LocalContext.current
    var extracted by remember(url) { mutableStateOf<Color?>(null) }

    LaunchedEffect(url) {
        if (url.isNullOrBlank()) return@LaunchedEffect
        extracted = withContext(Dispatchers.IO) {
            runCatching {
                val request = ImageRequest.Builder(context).data(url).allowHardware(false).build()
                val result = context.imageLoader.execute(request)
                val bitmap: Bitmap = when (val d = result.drawable) {
                    is BitmapDrawable -> d.bitmap
                    else -> null
                } ?: return@runCatching null
                val palette = Palette.from(bitmap).clearFilters().generate()
                val swatch = palette.vibrantSwatch ?: palette.dominantSwatch ?: palette.mutedSwatch
                swatch?.let { Color(it.rgb) }
            }.getOrNull()
        }
    }

    val target = extracted ?: Color(0xFF1C1C1E)
    val animated by animateColorAsState(
        targetValue = sanitize(target),
        animationSpec = tween(durationMillis = 600),
        label = "coverColor",
    )
    return animated
}

/** 压到 0.35 亮度上限，避免浅色封面把白字吃掉。 */
private fun sanitize(color: Color): Color {
    val max = 0.36f
    val luma = 0.299f * color.red + 0.587f * color.green + 0.114f * color.blue
    if (luma <= max) return color
    val k = max / luma
    return Color(color.red * k, color.green * k, color.blue * k)
}
