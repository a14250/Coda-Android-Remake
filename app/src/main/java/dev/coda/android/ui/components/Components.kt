package dev.coda.android.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import dev.coda.android.model.Track
import dev.coda.android.ui.theme.CodaStyle
import dev.coda.android.ui.theme.codaGlass
import dev.coda.android.ui.theme.Motion

/** 按压缩放修饰符：手指按下即缩小，松手回弹，没有过度弹跳。 */
@Composable
fun Modifier.pressScale(
    interaction: MutableInteractionSource,
    pressedScale: Float = 0.975f,
): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = Motion.press,
        label = "press",
    )
    return this.scale(scale)
}

/** 无涟漪点击：配按压回弹使用，避免两种反馈叠加。 */
@Composable
fun Modifier.tapNoRipple(onClick: () -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return this.then(
        Modifier.clickable(interactionSource = interaction, indication = null, onClick = onClick)
    )
}

@Composable
fun CodaCard(
    modifier: Modifier = Modifier,
    color: Color = CodaStyle.palette.card,
    shape: RoundedCornerShape = RoundedCornerShape(16.dp),
    content: @Composable () -> Unit,
) {
    Box(
        modifier
            .background(color, shape)
            .padding(horizontal = 2.dp, vertical = 2.dp),
    ) { content() }
}

@Composable
fun SectionHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = CodaStyle.palette.text)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = CodaStyle.palette.textSecondary,
                )
            }
        }
        trailing?.invoke()
    }
}

@Composable
fun EmptyState(
    title: String,
    hint: String? = null,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, color = CodaStyle.palette.textSecondary)
        if (hint != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                hint,
                style = MaterialTheme.typography.bodySmall,
                color = CodaStyle.palette.textTertiary,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        if (action != null) {
            Spacer(Modifier.height(10.dp))
            action()
        }
    }
}

@Composable
fun CoverThumb(url: String?, size: Int = 46, corner: Int = 10) {
    Box(
        Modifier
            .size(size.dp)
            .clip(RoundedCornerShape(corner.dp))
            .background(CodaStyle.palette.elevated),
        contentAlignment = Alignment.Center,
    ) {
        if (url.isNullOrBlank()) {
            Text("♪", color = CodaStyle.palette.textSecondary)
        } else {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * 曲目行：支持多选（长按进入选择模式）与"当前播放"高亮。
 * 选中态用强调色边框 + 勾选圆点表达，而不是整块换底色，避免列表花。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRow(
    track: Track,
    isCurrent: Boolean = false,
    selected: Boolean = false,
    selecting: Boolean = false,
    onTap: () -> Unit,
    onLongPress: () -> Unit = {},
) {
    val palette = CodaStyle.palette
    val interaction = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        targetValue = if (selected) palette.accentSoft else palette.card,
        animationSpec = androidx.compose.animation.core.tween(180),
        label = "rowBg",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .pressScale(interaction)
            .background(bg, RoundedCornerShape(14.dp))
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onTap,
                onLongClick = onLongPress,
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverThumb(track.album.coverUrl)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.name.ifBlank { "(未命名)" },
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (isCurrent) palette.accent else palette.text,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                track.artistNames.ifBlank { track.source },
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (track.durationMs > 0 && !selecting) {
            Spacer(Modifier.width(8.dp))
            Text(formatDuration(track.durationMs), style = MaterialTheme.typography.bodySmall, color = palette.textTertiary)
        }
        if (selecting) {
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(if (selected) palette.accent else palette.elevated),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                }
            }
        }
    }
}

/** 底部浮动操作条：多选时出现，压在列表下方、导航之上。 */
@Composable
fun SelectionBar(
    count: Int,
    modifier: Modifier = Modifier,
    actions: List<Pair<String, () -> Unit>>,
    onCancel: () -> Unit,
) {
    val palette = CodaStyle.palette
    Row(
        modifier
            .fillMaxWidth()
            .codaGlass(palette, RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("已选 $count", style = MaterialTheme.typography.bodyMedium, color = palette.text)
        Spacer(Modifier.width(6.dp))
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            actions.forEach { (label, action) ->
                Text(
                    label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (label.contains("删")) palette.danger else palette.accent,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.elevated)
                        .clickable { action() }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
            Text(
                "取消",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
                modifier = Modifier
                    .padding(start = 10.dp)
                    .clickable { onCancel() },
            )
        }
    }
}

fun formatDuration(ms: Long): String {
    val total = ms / 1000
    return "%d:%02d".format(total / 60, total % 60)
}
