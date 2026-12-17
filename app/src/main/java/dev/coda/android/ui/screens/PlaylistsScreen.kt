package dev.coda.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.coda.android.data.DownloadCenter
import dev.coda.android.data.LibraryRepository
import dev.coda.android.data.PlaylistEntity
import dev.coda.android.data.PlaylistTrackEntity
import dev.coda.android.model.AlbumRef
import dev.coda.android.model.ArtistRef
import dev.coda.android.model.Track
import dev.coda.android.player.PlayerViewModel
import dev.coda.android.ui.components.CreatePlaylistDialog
import dev.coda.android.ui.components.EmptyState
import dev.coda.android.ui.components.SelectionBar
import dev.coda.android.ui.components.SectionHeader
import dev.coda.android.ui.components.TrackRow
import dev.coda.android.ui.theme.CodaStyle
import dev.coda.android.ui.theme.codaGlass
import kotlinx.coroutines.launch

/**
 * 歌单：列表 → 详情。详情里长按进入多选，可批量下载、批量移除、整单播放。
 *
 * 歌单只存"键 + 展示字段"，播放时按 source + 原始 id 重新向插件要流，
 * 所以换音源后老歌单不会失效成一堆空条目。
 */
@Composable
fun PlaylistsScreen(
    library: LibraryRepository,
    player: PlayerViewModel,
    downloads: DownloadCenter,
    playlists: List<PlaylistEntity>,
    onOpenPlayer: () -> Unit,
    header: (@Composable () -> Unit)? = null,
) {
    val palette = CodaStyle.palette
    val scope = rememberCoroutineScope()
    var opened by remember { mutableStateOf<PlaylistEntity?>(null) }
    var creating by remember { mutableStateOf(false) }

    if (creating) {
        CreatePlaylistDialog(
            onDismiss = { creating = false },
            onCreate = { name ->
                scope.launch { library.createPlaylist(name) }
                creating = false
            },
        )
    }

    val current = opened
    if (current == null) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 178.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (header != null) {
                item { header() }
            }
            item {
                SectionHeader(
                    title = "我的歌单",
                    subtitle = "${playlists.size} 个",
                    modifier = Modifier.padding(bottom = 8.dp),
                ) {
                    Text(
                        "新建",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.accent,
                        modifier = Modifier
                            .clickableSimple { creating = true }
                            .padding(6.dp),
                    )
                }
            }
            if (playlists.isEmpty()) {
                item {
                    EmptyState(
                        title = "还没有歌单",
                        hint = "在首页长按歌曲进入多选，选好之后「加入歌单」",
                        action = {
                            Text(
                                "新建歌单",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.accent,
                                modifier = Modifier.clickableSimple { creating = true }.padding(6.dp),
                            )
                        },
                    )
                }
            }
            items(playlists, key = { it.id }) { playlist ->
                val tracks by library.playlistTracks(playlist.id).collectAsStateWithLifecycle(initialValue = emptyList())
                Row(
                    Modifier
                        .fillMaxWidth()
                        .codaGlass(palette, RoundedCornerShape(14.dp))
                        .clickableSimple { opened = playlist }
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(playlist.name, style = MaterialTheme.typography.bodyLarge, color = palette.text)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "${tracks.size} 首",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                        )
                    }
                    Text("›", color = palette.textTertiary)
                }
            }
        }
        return
    }

    PlaylistDetail(
        playlist = current,
        library = library,
        player = player,
        downloads = downloads,
        onBack = { opened = null },
        onOpenPlayer = onOpenPlayer,
        onDeleted = { opened = null },
    )
}

@Composable
private fun PlaylistDetail(
    playlist: PlaylistEntity,
    library: LibraryRepository,
    player: PlayerViewModel,
    downloads: DownloadCenter,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit,
    onDeleted: () -> Unit,
) {
    val palette = CodaStyle.palette
    val scope = rememberCoroutineScope()
    val rows by library.playlistTracks(playlist.id).collectAsStateWithLifecycle(initialValue = emptyList())
    val tracks = remember(rows) { rows.map { it.toTrack() } }

    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }

    fun reset() {
        selecting = false
        selected = emptySet()
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 178.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.KeyboardArrowLeft, contentDescription = "返回", tint = palette.text)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(playlist.name, style = MaterialTheme.typography.titleLarge, color = palette.text)
                        Text(
                            "${rows.size} 首",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                        )
                    }
                    if (rows.isNotEmpty()) {
                        Text(
                            if (selecting) "完成" else "选择",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.accent,
                            modifier = Modifier.clickableSimple { if (selecting) reset() else selecting = true }.padding(6.dp),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier
                            .background(palette.accent, RoundedCornerShape(12.dp))
                            .clickableSimple {
                                if (tracks.isNotEmpty()) {
                                    player.playPlaylist(playlist.name, tracks, 0)
                                    onOpenPlayer()
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.width(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("播放全部", style = MaterialTheme.typography.bodyMedium, color = androidx.compose.ui.graphics.Color.White)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "全选",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                        modifier = Modifier
                            .clickableSimple {
                                selecting = true
                                selected = tracks.map { it.key }.toSet()
                            }
                            .padding(8.dp),
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "删除歌单",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.danger,
                        modifier = Modifier
                            .clickableSimple {
                                scope.launch {
                                    library.deletePlaylist(playlist.id)
                                    onDeleted()
                                }
                            }
                            .padding(8.dp),
                    )
                }
                Spacer(Modifier.height(10.dp))
            }

            if (rows.isEmpty()) {
                item { EmptyState("歌单是空的", "去首页长按歌曲，多选后「加入歌单」") }
            }

            items(tracks, key = { it.key }) { track ->
                TrackRow(
                    track = track,
                    isCurrent = player.state.value.current?.key == track.key,
                    selected = track.key in selected,
                    selecting = selecting,
                    onTap = {
                        if (selecting) {
                            selected = if (track.key in selected) selected - track.key else selected + track.key
                        } else {
                            val index = tracks.indexOfFirst { it.key == track.key }
                            player.playPlaylist(playlist.name, tracks, index.coerceAtLeast(0))
                            onOpenPlayer()
                        }
                    },
                    onLongPress = {
                        selecting = true
                        selected = selected + track.key
                    },
                )
            }

            item { Spacer(Modifier.height(72.dp)) }
        }

        if (selecting) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                SelectionBar(
                    count = selected.size,
                    actions = listOf(
                        "下载" to {
                            downloads.enqueue(tracks.filter { it.key in selected })
                            reset()
                        },
                        "移除" to {
                            val keys = selected
                            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                keys.forEach { library.removeFromPlaylist(playlist.id, it) }
                            }
                            reset()
                        },
                    ),
                    onCancel = { reset() },
                )
            }
        }
    }
}

/** 歌单行还原成播放用的 Track：raw 留空，取流时走插件按 id 重新解析。 */
private fun PlaylistTrackEntity.toTrack(): Track {
    val idText = trackKey.substringAfter(':', trackKey)
    val source = trackKey.substringBefore(':', "")
    return Track(
        id = idText.toLongOrNull() ?: idText.hashCode().toLong(),
        name = title,
        artists = listOf(ArtistRef(name = artist)),
        album = AlbumRef(name = "", coverUrl = coverUrl),
        source = source,
        idText = idText,
    )
}
