package dev.coda.android.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * 设计令牌层（重构后所有颜色都从这里取，界面里不再出现字面量色值）。
 *
 * 取色参考 Apple 的系统语义色：分组背景 / 卡片 / 分隔线 / 主次三级文字 / 强调色。
 * 深色模式不是"把白底改黑"，而是同步压暗表面层级并提亮强调色，保证对比度不塌。
 */
@Immutable
data class CodaPalette(
    val background: Color,
    val card: Color,
    val elevated: Color,
    val hairline: Color,
    val text: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val accent: Color,
    val accentSoft: Color,
    val danger: Color,
    val dangerSoft: Color,
    val isDark: Boolean,
)

private val LightPalette = CodaPalette(
    background = Color(0xFFF7F7FA),
    card = Color(0xFFFFFFFF),
    elevated = Color(0xFFF2F2F7),
    hairline = Color(0xFFE5E5EA),
    text = Color(0xFF1C1C1E),
    textSecondary = Color(0xFF8A8A8E),
    textTertiary = Color(0xFFB0B0B5),
    accent = Color(0xFF5E5CE6),
    accentSoft = Color(0xFFECEBFF),
    danger = Color(0xFFB3261E),
    dangerSoft = Color(0xFFFFE9E7),
    isDark = false,
)

private val DarkPalette = CodaPalette(
    background = Color(0xFF0A0A0B),
    card = Color(0xFF1C1C1E),
    elevated = Color(0xFF242426),
    hairline = Color(0xFF2E2E31),
    text = Color(0xFFF2F2F7),
    textSecondary = Color(0xFF9A9AA0),
    textTertiary = Color(0xFF6C6C70),
    accent = Color(0xFF9B99FF),
    accentSoft = Color(0xFF23223A),
    danger = Color(0xFFFF6B63),
    dangerSoft = Color(0xFF3A1D1C),
    isDark = true,
)

val LocalCodaPalette = staticCompositionLocalOf { LightPalette }

/** 用法：`CodaStyle.palette.text`。 */
object CodaStyle {
    val palette: CodaPalette
        @Composable @ReadOnlyComposable get() = LocalCodaPalette.current
}

/** 动效常量：临界阻尼弹簧，不做回弹过冲（apple-design 的"物理但克制"）。 */
object Motion {
    val press = spring<Float>(dampingRatio = 0.92f, stiffness = Spring.StiffnessMediumLow)
    val settle = spring<Float>(dampingRatio = 1f, stiffness = Spring.StiffnessMedium)
    val enter = spring<Float>(dampingRatio = 0.86f, stiffness = Spring.StiffnessLow)
}

@Composable
fun CodaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkPalette else LightPalette
    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = palette.accent,
            background = palette.background,
            surface = palette.card,
            onPrimary = Color.White,
            onBackground = palette.text,
            onSurface = palette.text,
            surfaceVariant = palette.elevated,
            error = palette.danger,
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            background = palette.background,
            surface = palette.card,
            onPrimary = Color.White,
            onBackground = palette.text,
            onSurface = palette.text,
            surfaceVariant = palette.elevated,
            error = palette.danger,
        )
    }
    CompositionLocalProvider(LocalCodaPalette provides palette) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
