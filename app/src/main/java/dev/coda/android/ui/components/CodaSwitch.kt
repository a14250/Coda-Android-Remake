package dev.coda.android.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.coda.android.ui.theme.CodaStyle
import dev.coda.android.ui.theme.Motion
import dev.coda.android.ui.theme.codaGlass

/**
 * 胶囊开关：轨道是玻璃槽，滑块是白色圆片，带临界阻尼位移与轻微按压回弹。
 * 设置项一律用它，"开/关"两个汉字不再充当控件。
 */
@Composable
fun CodaSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = CodaStyle.palette
    val progress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = Motion.settle,
        label = "switchProgress",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 20.dp else 2.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "switchThumb",
    )
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(width = 46.dp, height = 28.dp)
            .clickable(interactionSource = interaction, indication = null) { onCheckedChange(!checked) },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .size(width = 46.dp, height = 28.dp)
                .scale(1f)
                .codaGlass(
                    palette,
                    CircleShape,
                    tint = androidx.compose.ui.graphics.lerp(palette.elevated, palette.accent, progress),
                ),
        )
        Box(
            Modifier
                .padding(start = thumbOffset)
                .size(24.dp)
                .background(Color.White.copy(alpha = if (palette.isDark) 0.94f else 1f), CircleShape),
        )
    }
}

/** 玻璃胶囊按钮：主要动作用实心（accent），次要动作用玻璃描边。 */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
) {
    val palette = CodaStyle.palette
    Box(
        modifier
            .then(
                if (accent) Modifier.background(palette.accent, RoundedCornerShape(12.dp))
                else Modifier.codaGlass(palette, RoundedCornerShape(12.dp))
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = if (accent) palette.background else palette.text,
        )
    }
}

/** 设置行：标题 + 说明 + 右侧开关（整行可点）。 */
@Composable
fun SettingRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = CodaStyle.palette
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = palette.text)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = palette.textTertiary)
            }
        }
        CodaSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
