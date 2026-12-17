package dev.coda.android.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import dev.coda.android.lyrics.LyricsParser
import dev.coda.android.player.PlayerViewModel

/**
 * 正在播放页。
 *
 * 动效判据（apple-design）：
 *  - 背景色随封面变化，600ms 交叉过渡，不做硬切
 *  - 暂停时封面轻微缩小（临界阻尼，无过冲），传达「停住了」而不是「坏了」
 *  - 歌词当前行放大加粗、其余行降透明度，滚动跟着播放进度走，用户手动滑动时暂不打断
 */
@Composable
fun NowPlayingScreen(
    state: PlayerViewModel.UiState,
    onBack: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onDownload: () -> Unit = {},
    onOpenQueue: () -> Unit = {},
    downloading: Boolean = false,
    isFavorite: Boolean = false,
    onToggleFavorite: () -> Unit = {},
) {
    val track = state.current ?: return
    val cover = track.album.coverUrl
    val base = rememberCoverColor(cover)
    val coverSize by animateDpAsState(
        targetValue = if (state.isPlaying) 260.dp else 236.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow),
        label = "coverSize",
    )
    val listState = rememberLazyListState()
    val active = state.activeLyricIndex

    LaunchedEffect(active) {
        if (active >= 0 && !listState.isScrollInProgress) {
            runCatching { listState.animateScrollToItem((active - 2).coerceAtLeast(0)) }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(base, Color(0xFF0B0B0C)))),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "收起", tint = Color.White)
                }
                Text(
                    "正在播放",
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                )
                if (downloading) {
                    androidx.compose.material3.CircularProgressIndicator(
                        modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White.copy(alpha = 0.8f)
                    )
                } else {
                    IconButton(onClick = onOpenQueue) {
                        Icon(
                            Icons.Rounded.QueueMusic,
                            contentDescription = "播放队列",
                            tint = Color.White.copy(alpha = 0.75f),
                        )
                    }
                IconButton(onClick = onDownload) {
                        Icon(
                            Icons.Rounded.Download,
                            contentDescription = "下载",
                            tint = Color.White.copy(alpha = 0.75f),
                        )
                    }
                }
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = if (isFavorite) "取消收藏" else "收藏",
                        tint = if (isFavorite) Color(0xFFFF5E7E) else Color.White.copy(alpha = 0.75f),
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
            AsyncImage(
                model = cover,
                contentDescription = null,
                modifier = Modifier
                    .size(coverSize)
                    .clip(RoundedCornerShape(18.dp))
                    .blur(0.dp),
            )

            Spacer(Modifier.height(24.dp))
            Text(
                track.name.ifBlank { "(未命名)" },
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                track.artistNames.ifBlank { track.source },
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 14.sp,
            )

            Spacer(Modifier.height(20.dp))
            if (state.lyrics.isEmpty()) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        if (state.error != null) state.error!! else "暂无歌词",
                        color = Color.White.copy(alpha = 0.45f),
                        fontSize = 14.sp,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    itemsIndexed(state.lyrics) { i, line ->
                        LyricLineView(
                            line = line,
                            isActive = i == active,
                            isPast = i < active,
                        )
                    }
                }
            }

            PlaybackBar(
                positionMs = state.positionMs,
                durationMs = state.durationMs,
                onSeek = onSeek,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onPrevious) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "上一首", tint = Color.White, modifier = Modifier.size(38.dp))
                }
                IconButton(onClick = onToggle, modifier = Modifier.size(72.dp)) {
                    val scale by animateFloatAsState(
                        targetValue = if (state.isPlaying) 1f else 1.04f,
                        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
                        label = "playScale",
                    )
                    Icon(
                        if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier
                            .size(56.dp)
                            .scale(scale),
                    )
                }
                IconButton(onClick = onNext) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "下一首", tint = Color.White, modifier = Modifier.size(38.dp))
                }
            }
            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun LyricLineView(line: LyricsParser.Line, isActive: Boolean, isPast: Boolean) {
    val alpha by animateFloatAsState(
        targetValue = when {
            isActive -> 1f
            isPast -> 0.28f
            else -> 0.45f
        },
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "lyricAlpha",
    )
    val size by animateFloatAsState(
        targetValue = if (isActive) 19f else 16f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "lyricSize",
    )
    Text(
        text = line.text,
        color = Color.White.copy(alpha = alpha),
        fontSize = size.sp,
        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun PlaybackBar(positionMs: Long, durationMs: Long, onSeek: (Long) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Slider(
            value = if (durationMs > 0) positionMs.toFloat() / durationMs else 0f,
            onValueChange = { frac -> if (durationMs > 0) onSeek((frac * durationMs).toLong()) },
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White.copy(alpha = 0.85f),
                inactiveTrackColor = Color.White.copy(alpha = 0.22f),
            ),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(format(positionMs), color = Color.White.copy(alpha = 0.5f), fontSize = 11.sp)
            Text(format(durationMs), color = Color.White.copy(alpha = 0.5f), fontSize = 11.sp)
        }
    }
}

private fun format(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val m = total / 60
    val s = total % 60
    return "%d:%02d".format(m, s)
}
