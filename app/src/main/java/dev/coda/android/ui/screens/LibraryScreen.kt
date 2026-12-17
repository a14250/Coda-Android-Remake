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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import dev.coda.android.data.AccountCenter
import dev.coda.android.data.DownloadCenter
import dev.coda.android.data.LibraryRepository
import dev.coda.android.data.PlaylistEntity
import dev.coda.android.model.Track
import dev.coda.android.player.PlayerViewModel
import dev.coda.android.ui.components.CoverThumb
import dev.coda.android.ui.components.EmptyState
import dev.coda.android.ui.components.LoginSheet
import dev.coda.android.ui.components.SectionHeader
import dev.coda.android.ui.components.TrackRow
import dev.coda.android.ui.components.tapNoRipple
import dev.coda.android.ui.theme.CodaStyle
import dev.coda.android.ui.theme.codaGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「我的」：多平台账号（一家一行，各自登录/退出）+ 各账号云歌单（可折叠）
 * + 我喜欢的音乐 + 本地歌单。
 *
 * 账号之间完全隔离：每个账号的歌单用自己那个插件拉曲目，不会串台。
 */
@Composable
fun LibraryScreen(
    account: AccountCenter,
    library: LibraryRepository,
    player: PlayerViewModel,
    downloads: DownloadCenter,
    playlists: List<PlaylistEntity>,
    onOpenPlayer: () -> Unit,
    pluginRevision: Int = 0,
) {
    val palette = CodaStyle.palette
    val state by account.state.collectAsStateWithLifecycle()
    val favorites by library.favorites.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()

    var loginTarget by remember { mutableStateOf<AccountCenter.AccountView?>(null) }
    var openedPlatform by remember { mutableStateOf<Pair<String, AccountCenter.PlatformPlaylist>?>(null) }
    var showFavorites by remember { mutableStateOf(false) }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }

    // 装/卸/启停插件后账号行要跟着重建，不能等重进应用
    LaunchedEffect(pluginRevision) { account.refreshAll() }

    loginTarget?.let { target ->
        LoginSheet(
            account = account,
            pluginId = target.pluginId,
            pluginName = target.name,
            onDismiss = { loginTarget = null },
        )
    }

    if (showFavorites) {
        FavoritesScreen(
            favorites = favorites,
            player = player,
            onBack = { showFavorites = false },
            onOpenPlayer = onOpenPlayer,
        )
        return
    }

    openedPlatform?.let { (pluginId, playlist) ->
        PlatformPlaylistScreen(
            account = account,
            pluginId = pluginId,
            playlist = playlist,
            library = library,
            player = player,
            onBack = { openedPlatform = null },
            onOpenPlayer = onOpenPlayer,
        )
        return
    }

    PlaylistsScreen(
        library = library,
        player = player,
        downloads = downloads,
        playlists = playlists,
        onOpenPlayer = onOpenPlayer,
        header = {
            Column(Modifier.padding(bottom = 6.dp)) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .codaGlass(palette, RoundedCornerShape(14.dp))
                    .tapNoRipple { showFavorites = true }
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("♥", color = androidx.compose.ui.graphics.Color(0xFFFF5E7E), modifier = Modifier.width(26.dp))
                Column(Modifier.weight(1f)) {
                    Text("我喜欢的音乐", style = MaterialTheme.typography.bodyMedium, color = palette.text)
                    Text(
                        "${favorites.size} 首 · 本机收藏",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                    )
                }
                Text("›", color = palette.textTertiary)
            }
                Spacer(Modifier.height(12.dp))

                SectionHeader(
                    title = "账号",
                    subtitle = "${state.accounts.count { it.loggedIn }} / ${state.accounts.size} 个平台已连接",
                    modifier = Modifier.padding(bottom = 6.dp),
                ) {
                    if (state.loading) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.8.dp, color = palette.accent)
                    } else {
                        Text(
                            "刷新",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.accent,
                            modifier = Modifier
                                .tapNoRipple { scope.launch { account.refreshAll() } }
                                .padding(6.dp),
                        )
                    }
                }

                state.accounts.forEach { view ->
                    val open = expanded[view.pluginId] ?: false
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .codaGlass(palette, RoundedCornerShape(16.dp)),
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .tapNoRipple { expanded[view.pluginId] = !open }
                                .padding(horizontal = 12.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(42.dp)
                                    .clip(CircleShape)
                                    .background(palette.elevated),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (view.avatarUrl != null) {
                                    AsyncImage(
                                        model = view.avatarUrl,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Text("♪", color = palette.textSecondary)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(view.name, style = MaterialTheme.typography.bodyLarge, color = palette.text)
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    when {
                                        !view.loggedIn -> "未登录"
                                        view.membershipName != null -> "${view.nickname ?: "已登录"} · ${view.membershipName}"
                                        view.isMember -> "${view.nickname ?: "已登录"} · 会员"
                                        else -> view.nickname ?: "已登录"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (view.loggedIn && view.isMember) palette.accent else palette.textSecondary,
                                    maxLines = 1,
                                )
                            }
                            if (view.loading) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.8.dp, color = palette.accent)
                            } else {
                                Text(
                                    if (view.loggedIn) "退出" else "登录",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (view.loggedIn) palette.textTertiary else palette.accent,
                                    modifier = Modifier
                                        .tapNoRipple {
                                            if (view.loggedIn) {
                                                scope.launch { account.logout(view.pluginId) }
                                            } else {
                                                loginTarget = view
                                            }
                                        }
                                        .padding(8.dp),
                                )
                            }
                            if (view.playlists.isNotEmpty()) {
                                Icon(
                                    if (open) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = palette.textTertiary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }

                        view.error?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.danger,
                                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                            )
                        }

                        if (open && view.playlists.isNotEmpty()) {
                            Column(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) {
                                view.playlists.forEach { pl ->
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .tapNoRipple { openedPlatform = view.pluginId to pl }
                                            .padding(vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        CoverThumb(pl.coverUrl, size = 38, corner = 8)
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                (if (pl.isLiked) "♥ " else "") + pl.title.ifBlank { "(未命名歌单)" },
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = palette.text,
                                                maxLines = 1,
                                            )
                                            if (pl.trackCount > 0) {
                                                Text(
                                                    "${pl.trackCount} 首",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = palette.textSecondary,
                                                )
                                            }
                                        }
                                        Text("›", color = palette.textTertiary)
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                            }
                        }
                    }
                }

            }
        },
    )
}

/** 我喜欢的音乐：本机收藏（与平台账号无关）。 */
@Composable
private fun FavoritesScreen(
    favorites: List<dev.coda.android.data.FavoriteEntity>,
    player: PlayerViewModel,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit,
) {
    val palette = CodaStyle.palette
    val tracks = remember(favorites) { favorites.map { it.toTrack() } }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 178.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Rounded.KeyboardArrowLeft, contentDescription = "返回", tint = palette.text)
                }
                Column(Modifier.weight(1f)) {
                    Text("我喜欢的音乐", style = MaterialTheme.typography.titleLarge, color = palette.text)
                    Text("${tracks.size} 首", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                }
                Text(
                    "播放全部",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.accent,
                    modifier = Modifier
                        .tapNoRipple {
                            if (tracks.isNotEmpty()) {
                                player.playPlaylist(FAVORITES_TITLE, tracks, 0)
                                onOpenPlayer()
                            }
                        }
                        .padding(8.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
        }

        if (tracks.isEmpty()) {
            item { EmptyState("还没收藏", "在播放页点右上角的心，就会出现在这里") }
        }

        items(tracks, key = { it.key }) { track ->
            TrackRow(
                track = track,
                isCurrent = player.state.value.current?.key == track.key,
                onTap = {
                    val index = tracks.indexOfFirst { it.key == track.key }
                    player.playPlaylist(FAVORITES_TITLE, tracks, index.coerceAtLeast(0))
                    onOpenPlayer()
                },
            )
        }
    }
}

private fun dev.coda.android.data.FavoriteEntity.toTrack(): Track {
    val idText = trackKey.substringAfter(':', trackKey)
    val source = trackKey.substringBefore(':', "")
    return Track(
        id = idText.toLongOrNull() ?: idText.hashCode().toLong(),
        name = title,
        artists = listOf(dev.coda.android.model.ArtistRef(name = artist)),
        album = dev.coda.android.model.AlbumRef(name = album, coverUrl = coverUrl),
        source = source,
        idText = idText,
    )
}

/** 云歌单详情：用该账号所属插件拉曲目 → 播放 / 整单导入本地歌单。 */
@Composable
private fun PlatformPlaylistScreen(
    account: AccountCenter,
    pluginId: String,
    playlist: AccountCenter.PlatformPlaylist,
    library: LibraryRepository,
    player: PlayerViewModel,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit,
) {
    val palette = CodaStyle.palette
    val scope = rememberCoroutineScope()
    var tracks by remember(playlist.id) { mutableStateOf<List<Track>>(emptyList()) }
    var loading by remember(playlist.id) { mutableStateOf(true) }
    var message by remember(playlist.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(playlist.id) {
        loading = true
        tracks = withContext(Dispatchers.IO) { account.playlistSongs(pluginId, playlist.raw) }
        loading = false
        if (tracks.isEmpty()) message = "没取到曲目（可能要会员，或歌单仅自己可见）"
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 178.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Rounded.KeyboardArrowLeft, contentDescription = "返回", tint = palette.text)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        playlist.title.ifBlank { "(未命名歌单)" },
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.text,
                    )
                    Text("${tracks.size} 首 · 云歌单", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                }
                if (loading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = palette.accent)
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "播放全部",
                    style = MaterialTheme.typography.bodyMedium,
                    color = androidx.compose.ui.graphics.Color.White,
                    modifier = Modifier
                        .background(palette.accent, RoundedCornerShape(12.dp))
                        .tapNoRipple {
                            if (tracks.isNotEmpty()) {
                                player.playPlaylist(playlist.title, tracks, 0)
                                onOpenPlayer()
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    "导入本地",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.accent,
                    modifier = Modifier
                        .tapNoRipple {
                            if (tracks.isNotEmpty()) {
                                scope.launch {
                                    val id = library.createPlaylist(playlist.title.ifBlank { "云歌单" })
                                    withContext(Dispatchers.IO) {
                                        tracks.forEach { library.addToPlaylist(id, it) }
                                    }
                                    message = "已导入 ${tracks.size} 首到「${playlist.title}」"
                                }
                            }
                        }
                        .padding(8.dp),
                )
            }
            message?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
            }
            Spacer(Modifier.height(8.dp))
        }

        if (!loading && tracks.isEmpty()) {
            item { EmptyState("这个歌单是空的", "换个歌单，或先在平台里收藏一些歌") }
        }

        items(tracks, key = { it.key }) { track ->
            TrackRow(
                track = track,
                isCurrent = player.state.value.current?.key == track.key,
                onTap = {
                    val index = tracks.indexOfFirst { it.key == track.key }
                    player.playPlaylist(playlist.title, tracks, index.coerceAtLeast(0))
                    onOpenPlayer()
                },
            )
        }
    }
}


private const val FAVORITES_TITLE = "我喜欢的音乐"
