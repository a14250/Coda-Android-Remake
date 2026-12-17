package dev.coda.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.roundToInt
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import dev.coda.android.ui.theme.glassBackdropSource
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.coda.android.player.PlayerViewModel
import dev.coda.android.ui.MiniPlayer
import dev.coda.android.ui.NowPlayingScreen
import dev.coda.android.ui.screens.DownloadsScreen
import dev.coda.android.ui.screens.HomeScreen
import dev.coda.android.ui.screens.LibraryScreen
import dev.coda.android.ui.screens.clickableSimple
import dev.coda.android.ui.screens.SourcesScreen
import dev.coda.android.ui.theme.CodaStyle
import dev.coda.android.ui.theme.CodaTheme
import dev.coda.android.ui.theme.Motion
import dev.coda.android.ui.theme.codaGlass
import dev.coda.android.ui.theme.codaGlassBar
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch

/**
 * 应用外壳：四个底部页签（首页 / 歌单 / 下载 / 音源）+ 迷你播放条 + 全屏播放页。
 *
 * 导航只管"当前在哪个页签"和"播放页是否展开"，各页面自己持有列表与多选状态，
 * 换页签不会互相打断（列表滚动位置也保留在各自 composition 内）。
 */
class MainActivity : ComponentActivity() {

    private val player: PlayerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CodaTheme {
                Surface(color = CodaStyle.palette.background) {
                    CodaApp(player)
                }
            }
        }
    }

    @Composable
    private fun CodaApp(vm: PlayerViewModel) {
        val app = application as CodaApplication
        val scope = rememberCoroutineScope()
        val state by vm.state.collectAsStateWithLifecycle()
        val playlists by app.library.playlists.collectAsStateWithLifecycle(initialValue = emptyList())

        val pagerState = rememberPagerState(pageCount = { 4 })
        var showPlayer by remember { mutableStateOf(false) }
        var showQueue by remember { mutableStateOf(false) }
        var crash by remember { mutableStateOf(app.lastCrash()) }
        val pluginRevision by app.plugins.revision.collectAsState()
        val glassModeKey by app.settings.glassMode.collectAsStateWithLifecycle()
        val glassAlphaPct by app.settings.glassAlpha.collectAsStateWithLifecycle()
        val glassBlurDp by app.settings.glassBlur.collectAsStateWithLifecycle()
        val glassStyle = dev.coda.android.ui.theme.GlassStyle(
            mode = dev.coda.android.ui.theme.GlassMode.of(glassModeKey),
            alphaPercent = glassAlphaPct,
            blurDp = glassBlurDp,
        )
        var askFolder by remember { mutableStateOf(false) }
        var pendingTrack by remember { mutableStateOf<dev.coda.android.model.Track?>(null) }

        // 首次下载先引导目录（SAF 一次性授权后长期有效），再问音质
        fun startDownload(track: dev.coda.android.model.Track?) {
            if (track == null) return
            if (app.downloader.treeUri == null && !app.settings.folderAsked) {
                pendingTrack = track
                askFolder = true
            } else {
                pendingTrack = track
            }
        }

        val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) app.downloader.setFolder(uri)
        }

        val backdropLayer = androidx.compose.ui.graphics.rememberGraphicsLayer()
        val glassBackdrop = remember { dev.coda.android.ui.theme.GlassBackdrop() }

        Box(Modifier.fillMaxSize().background(CodaStyle.palette.background)) {
            androidx.compose.runtime.CompositionLocalProvider(
                dev.coda.android.ui.theme.LocalGlassStyle provides glassStyle,
                dev.coda.android.ui.theme.LocalGlassBackdrop provides glassBackdrop,
            ) {
            // 内容层：录进 GraphicsLayer，底部玻璃从中实时采样做模糊
            Box(Modifier.fillMaxSize().glassBackdropSource(glassBackdrop, backdropLayer)) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1,
            ) { page ->
                    Box(Modifier.fillMaxSize().statusBarsPadding()) {
                    when (page) {
                        0 -> HomeScreen(
                            plugins = app.plugins,
                            player = vm,
                            library = app.library,
                            downloads = app.downloads,
                            playlists = playlists,
                            onOpenPlayer = { showPlayer = true },
                            onCreatePlaylist = { name -> scope.launch { app.library.createPlaylist(name) } },
                            crashText = crash,
                            onDismissCrash = {
                                app.clearCrash()
                                crash = null
                            },
                        )

                        1 -> LibraryScreen(
                            pluginRevision = pluginRevision,
                            account = app.account,
                            library = app.library,
                            player = vm,
                            downloads = app.downloads,
                            playlists = playlists,
                            onOpenPlayer = { showPlayer = true },
                        )

                        2 -> DownloadsScreen(
                            library = app.library,
                            downloader = app.downloader,
                            center = app.downloads,
                        )

                        else -> SourcesScreen(
                            plugins = app.plugins,
                            downloader = app.downloader,
                            settings = app.settings,
                            onPickFolder = { runCatching { folderPicker.launch(null) } },
                            onChanged = {},
                        )
                    }
                }
            }
            } // 记录层结束

            // 迷你播放条与底部胶囊浮在内容之上（玻璃透出下面的封面），各页用 150dp 底部留白让位
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            ) {
                if (state.current != null) {
                    MiniPlayer(
                        state = state,
                        onOpen = { showPlayer = true },
                        onToggle = vm::toggle,
                        onPrevious = vm::previous,
                        onNext = { vm.next() },
                        onOpenQueue = { showQueue = true },
                    )
                }

                BottomNav(
                    selected = pagerState.currentPage,
                    onSelect = { page -> scope.launch { pagerState.animateScrollToPage(page) } },
                    pagerState = pagerState,
                )
            }

            AnimatedVisibility(
                visible = showPlayer && state.current != null,
                enter = slideInVertically(animationSpec = tween(320)) { it } + fadeIn(tween(200)),
                exit = slideOutVertically(animationSpec = tween(260)) { it } + fadeOut(tween(160)),
            ) {
                NowPlayingScreen(
                    state = state,
                    onBack = { showPlayer = false },
                    onToggle = vm::toggle,
                    onNext = { vm.next() },
                    onPrevious = vm::previous,
                    onSeek = vm::seekTo,
                    onDownload = { startDownload(state.current) },
                    downloading = state.downloading,
                    isFavorite = state.isFavorite,
                    onToggleFavorite = { vm.toggleFavorite() },
                    onOpenQueue = { showQueue = true },
                )
            }

            AnimatedVisibility(
                visible = showQueue,
                enter = slideInVertically(animationSpec = tween(320)) { it } + fadeIn(tween(200)),
                exit = slideOutVertically(animationSpec = tween(260)) { it } + fadeOut(tween(160)),
            ) {
                androidx.compose.foundation.layout.Box(
                    Modifier
                        .fillMaxSize()
                        .background(CodaStyle.palette.background)
                ) {
                    dev.coda.android.ui.screens.QueueScreen(
                        state = state,
                        onBack = { showQueue = false },
                        onPick = { index ->
                            vm.playAt(index)
                            showQueue = false
                        },
                        onRemove = vm::removeFromQueue,
                        onClear = {
                            vm.clearQueue()
                            showQueue = false
                        },
                    )
                }
            }

            if (askFolder) {
                CodaDialog(
                    title = "选用哪个文件夹存歌？",
                    body = "点「选择文件夹」会打开系统文件面板，把音乐放到你指定的目录（例如 Download/Coda）。" +
                        "授权一次长期有效，之后不再询问。也可以先用应用内目录，随时在「音源」页改。",
                    confirm = "选择文件夹",
                    dismiss = "先用应用内目录",
                    onConfirm = {
                        askFolder = false
                        app.settings.folderAsked = true
                        runCatching { folderPicker.launch(null) }
                    },
                    onDismiss = {
                        askFolder = false
                        app.settings.folderAsked = true
                    },
                )
            }

            pendingTrack?.let { track ->
                CodaQualityDialog(
                    title = track.name.ifBlank { "这首歌" },
                    defaultQuality = app.settings.downloadQuality.value,
                    onPick = { q ->
                        vm.downloadCurrent(q)
                        pendingTrack = null
                    },
                    onDismiss = { pendingTrack = null },
                )
            }
            }
        }
    }

    /**
     * 底部页签：整条胶囊就是一个"可以拖着翻页"的把手。
     * 手指在胶囊上左右拖，页面（以及选中框）实时跟手走；松手按最近的页吸附过渡。
     */
    @Composable
    private fun BottomNav(selected: Int, onSelect: (Int) -> Unit, pagerState: androidx.compose.foundation.pager.PagerState) {
        val palette = CodaStyle.palette
        val density = LocalDensity.current
        val scope = rememberCoroutineScope()
        val count = pagerState.pageCount
        var barWidth by remember { mutableStateOf(0) }
        val itemPx = if (barWidth > 0) barWidth.toFloat() / count else 0f
        // 页码是连续值：拖到一半就停在两页之间，框跟着走
        val pagePos = pagerState.currentPage + pagerState.currentPageOffsetFraction

        Box(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp)
                .padding(top = 4.dp, bottom = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .fillMaxWidth(0.82f)
                    .height(70.dp)
                    .codaGlassBar(palette, RoundedCornerShape(35.dp))
                    .onSizeChanged { barWidth = it.width }
                    .draggable(
                        state = rememberDraggableState { delta ->
                            // 反转方向：手指往右推 = 往后一页；再按 2.2 倍放大，短距离就能翻过去
                            scope.launch { pagerState.scrollBy(delta * 2.2f) }
                        },
                        orientation = androidx.compose.foundation.gestures.Orientation.Horizontal,
                        onDragStopped = {
                            val target = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                                .roundToInt().coerceIn(0, count - 1)
                            pagerState.animateScrollToPage(target)
                        },
                    ),
            ) {
                // 选中框：位置完全由 pager 的连续页码决定，所以拖到哪儿它就在哪儿
                Box(
                    Modifier
                        .offset { androidx.compose.ui.unit.IntOffset((pagePos * itemPx).roundToInt(), 0) }
                        .width(with(density) { itemPx.toDp() })
                        .fillMaxHeight()
                        .padding(horizontal = 6.dp, vertical = 9.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .background(palette.accent.copy(alpha = 0.18f)),
                )
                Row(
                    Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    NavItem("首页", Icons.Rounded.Home, selected == 0) { onSelect(0) }
                    NavItem("我的", Icons.Rounded.LibraryMusic, selected == 1) { onSelect(1) }
                    NavItem("下载", Icons.Rounded.Download, selected == 2) { onSelect(2) }
                    NavItem("设置", Icons.Rounded.Settings, selected == 3) { onSelect(3) }
                }
            }
        }
    }

    @Composable
    private fun androidx.compose.foundation.layout.RowScope.NavItem(
        label: String,
        icon: ImageVector,
        active: Boolean,
        onClick: () -> Unit,
    ) {
        val palette = CodaStyle.palette
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        val scale by animateFloatAsState(
            targetValue = if (pressed) 0.94f else 1f,
            animationSpec = Motion.press,
            label = "navPress",
        )
        val glow by animateFloatAsState(
            targetValue = if (active) 1f else 0f,
            animationSpec = Motion.settle,
            label = "navGlow",
        )
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(horizontal = 3.dp, vertical = 5.dp)
                .clip(RoundedCornerShape(28.dp))
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .graphicsLayer { scaleX = scale; scaleY = scale },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    icon,
                    contentDescription = label,
                    tint = if (active) palette.accent else palette.textTertiary,
                    modifier = Modifier.size(24.dp),
                )
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) palette.accent else palette.textTertiary,
                )
            }
        }
    }
}

@Composable
private fun CodaDialog(
    title: String,
    body: String,
    confirm: String,
    dismiss: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = CodaStyle.palette
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(palette.elevated, RoundedCornerShape(22.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = palette.text)
            Text(body, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .weight(1f)
                        .codaGlass(palette, RoundedCornerShape(12.dp))
                        .clickableSimple(onDismiss)
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(dismiss, style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary) }
                Box(
                    Modifier
                        .weight(1f)
                        .background(palette.accent, RoundedCornerShape(12.dp))
                        .clickableSimple(onConfirm)
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(confirm, style = MaterialTheme.typography.bodyMedium, color = palette.background) }
            }
        }
    }
}

/** 单曲下载前问档位；给了「按默认」一键路径，不强迫每次挑。 */
@Composable
private fun CodaQualityDialog(
    title: String,
    defaultQuality: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = CodaStyle.palette
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(palette.elevated, RoundedCornerShape(22.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Text("下载《$title》", style = MaterialTheme.typography.titleMedium, color = palette.text)
            Text(
                "选一档音质，取不到会自动往下降（可在「音源 → 音质」设默认）",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
            )
            dev.coda.android.data.CodaSettings.options.forEach { (id, label) ->
                val isDefault = id == defaultQuality
                Row(
                    Modifier
                        .fillMaxWidth()
                        .codaGlass(palette, RoundedCornerShape(12.dp))
                        .clickableSimple { onPick(id) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.text,
                        modifier = Modifier.weight(1f),
                    )
                    if (isDefault) {
                        Text("默认", style = MaterialTheme.typography.bodySmall, color = palette.accent)
                    }
                }
            }
        }
    }
}
