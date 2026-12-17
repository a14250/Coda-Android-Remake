package dev.coda.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.coda.android.data.DownloadCenter
import dev.coda.android.data.LibraryRepository
import dev.coda.android.data.PlaylistEntity
import dev.coda.android.model.Track
import dev.coda.android.player.PlayerViewModel
import dev.coda.android.plugin.PluginManager
import dev.coda.android.ui.components.AddToPlaylistDialog
import dev.coda.android.ui.components.EmptyState
import dev.coda.android.ui.components.SelectionBar
import dev.coda.android.ui.components.TrackRow
import dev.coda.android.ui.theme.CodaStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 首页：榜单 + 搜索 + 多选。
 * 长按任意曲目进入选择模式，选中后可批量下载或加入歌单。
 */
@Composable
fun HomeScreen(
    plugins: PluginManager,
    player: PlayerViewModel,
    library: LibraryRepository,
    downloads: DownloadCenter,
    playlists: List<PlaylistEntity>,
    onOpenPlayer: () -> Unit,
    onCreatePlaylist: (String) -> Unit,
    crashText: String?,
    onDismissCrash: () -> Unit,
) {
    val palette = CodaStyle.palette
    val scope = rememberCoroutineScope()

    var keyword by remember { mutableStateOf("") }
    var tracks by remember { mutableStateOf<List<Track>>(emptyList()) }
    var title by remember { mutableStateOf("热门") }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showAddSheet by remember { mutableStateOf(false) }

    fun resetSelection() {
        selecting = false
        selected = emptySet()
    }

    fun loadHome() {
        loading = true
        error = null
        title = "热门"
        resetSelection()
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { plugins.homeSongs() } }
            loading = false
            result.onSuccess {
                tracks = it
                if (it.isEmpty()) error = "这个音源没给首页榜单，直接搜歌也一样的"
            }.onFailure { e ->
                error = "拉取失败：" + (e.message ?: e::class.java.simpleName)
            }
        }
    }

    fun runSearch() {
        if (keyword.isBlank()) return
        loading = true
        error = null
        title = "「${keyword.trim()}」"
        resetSelection()
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { plugins.search(keyword.trim()) } }
            loading = false
            result.onSuccess {
                tracks = it
                if (it.isEmpty()) error = "没搜到「${keyword.trim()}」，换个关键词或换个音源试试"
            }.onFailure { e ->
                error = "搜索失败：" + (e.message ?: e::class.java.simpleName)
            }
        }
    }

    LaunchedEffect(Unit) { loadHome() }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 178.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item {
                Column(Modifier.padding(top = 6.dp, bottom = 6.dp)) {
                    if (crashText != null) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(bottom = 10.dp)
                                .background(palette.dangerSoft, RoundedCornerShape(12.dp))
                                .padding(12.dp),
                        ) {
                            Text(
                                "上次运行崩过一次，堆栈已存下来（可截图发我）",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.danger,
                            )
                            Row {
                                TextButton(onClick = { onDismissCrash() }) { Text("知道了") }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Coda", style = MaterialTheme.typography.headlineLarge, color = palette.text)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "好的音乐，没有围墙 · Android",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary,
                            )
                        }
                        Text(
                            plugins.installedSources()
                                .firstOrNull { it.first == plugins.currentSourceId() }
                                ?.second ?: "未选音源",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    TextField(
                        value = keyword,
                        onValueChange = { keyword = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("搜索歌曲", color = palette.textTertiary) },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = palette.textTertiary) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = TextFieldDefaults.colors(
                            focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                            unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                            focusedContainerColor = palette.card,
                            unfocusedContainerColor = palette.card,
                            focusedTextColor = palette.text,
                            unfocusedTextColor = palette.text,
                            cursorColor = palette.accent,
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, style = MaterialTheme.typography.titleMedium, color = palette.text)
                        Spacer(Modifier.width(8.dp))
                        if (!loading && tracks.isNotEmpty()) {
                            Text("${tracks.size} 首", style = MaterialTheme.typography.bodySmall, color = palette.textTertiary)
                        }
                        Spacer(Modifier.weight(1f))
                        if (loading) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.6.dp, color = palette.accent)
                        } else if (tracks.isNotEmpty()) {
                            Text(
                                if (selecting) "完成" else "选择",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.accent,
                                modifier = Modifier
                                    .clickableSimple {
                                        if (selecting) resetSelection() else selecting = true
                                    }
                                    .padding(6.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }

            if (error != null) {
                item {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(palette.elevated, RoundedCornerShape(12.dp))
                            .padding(14.dp),
                    ) {
                        Text(error!!, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "重试",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.accent,
                            modifier = Modifier.clickableSimple {
                                if (keyword.isBlank()) loadHome() else runSearch()
                            }.padding(vertical = 4.dp),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }

            if (!loading && tracks.isEmpty() && error == null) {
                item { EmptyState("这里什么都没有", "换个关键词，或去「音源」里换一个源") }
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
                            player.playPlaylist(title, tracks, tracks.indexOf(track).coerceAtLeast(0))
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
                            resetSelection()
                        },
                        "加入歌单" to { if (selected.isNotEmpty()) showAddSheet = true },
                    ),
                    onCancel = { resetSelection() },
                )
            }
        }
    }

    if (showAddSheet) {
        AddToPlaylistDialog(
            playlists = playlists,
            count = selected.size,
            onDismiss = { showAddSheet = false },
            onPick = { playlist ->
                val picked = tracks.filter { it.key in selected }
                scope.launch(Dispatchers.IO) {
                    picked.forEach { library.addToPlaylist(playlist.id, it) }
                }
                showAddSheet = false
                resetSelection()
            },
            onCreate = { name ->
                onCreatePlaylist(name)
            },
        )
    }
}

/** 小的点击修饰（无波纹，避免跟按压回弹打架）。 */
@Composable
fun Modifier.clickableSimple(onClick: () -> Unit): Modifier {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    return this.then(
        Modifier.clickable(
            interactionSource = interaction,
            indication = null,
            onClick = onClick,
        )
    )
}
