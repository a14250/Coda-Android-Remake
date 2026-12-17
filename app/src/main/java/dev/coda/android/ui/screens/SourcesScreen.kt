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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.coda.android.data.Downloader
import dev.coda.android.plugin.PluginManager
import dev.coda.android.plugin.RepoEntry
import dev.coda.android.ui.components.SectionHeader
import dev.coda.android.ui.theme.CodaStyle
import dev.coda.android.ui.theme.codaGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 音源页（原来挂在顶部按钮上的「音乐源/插件源」现在落到这里，做成分段切换）。
 *
 * 音乐源：已装音源列表、切换当前、删除、下载位置。
 * 插件源：填源地址 → 列插件 → 一键安装（下载 → sha256 → 解包 → 激活）。
 */
@Composable
fun SourcesScreen(
    plugins: PluginManager,
    downloader: Downloader,
    settings: dev.coda.android.data.CodaSettings,
    onPickFolder: () -> Unit,
    onChanged: () -> Unit,
) {
    val palette = CodaStyle.palette
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current

    var tab by remember { mutableStateOf(1) }
    var sources by remember { mutableStateOf(plugins.installedSources()) }
    var rows by remember { mutableStateOf(plugins.installedDetailed()) }
    var currentSource by remember { mutableStateOf(plugins.currentSourceId()) }
    var folderLabel by remember { mutableStateOf(downloader.folderLabel()) }

    var url by remember { mutableStateOf(plugins.savedRepoUrl()) }
    var sourceName by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<RepoEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var installing by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var installed by remember { mutableStateOf(plugins.installedIds()) }
    var playQ by remember { mutableStateOf(settings.playQuality.value) }
    var dlQ by remember { mutableStateOf(settings.downloadQuality.value) }
    var autoDown by remember { mutableStateOf(settings.autoDowngrade.value) }
    var sidecars by remember { mutableStateOf(settings.saveSidecars.value) }
    var splitFolders by remember { mutableStateOf(settings.splitFolders.value) }
    var statusLyric by remember { mutableStateOf(settings.statusLyric.value) }
    var islandLyric by remember { mutableStateOf(settings.islandLyric.value) }
    var glassModeKey by remember { mutableStateOf(settings.glassMode.value) }
    var glassAlphaPct by remember { mutableStateOf(settings.glassAlpha.value) }
    var glassBlurDp by remember { mutableStateOf(settings.glassBlur.value) }

    fun refresh() {
        sources = plugins.installedSources()
        rows = plugins.installedDetailed()
        currentSource = plugins.currentSourceId()
        installed = plugins.installedIds()
        folderLabel = downloader.folderLabel()
    }

    var importMsg by remember { mutableStateOf<String?>(null) }
    val pickBundle = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        importMsg = "正在导入…"
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val text = context.contentResolver.openInputStream(uri)?.use {
                        it.readBytes().toString(Charsets.UTF_8)
                    } ?: throw IllegalStateException("读不到这个文件")
                    plugins.importBundleJson(text)
                }
            }
            r.onSuccess { ids ->
                importMsg = "已导入 ${ids.size} 个插件：" + ids.joinToString("、")
                refresh()
                onChanged()
            }.onFailure { importMsg = "导入失败：" + (it.message ?: it::class.java.simpleName) }
        }
    }

    val revision = plugins.revision.collectAsState()
    LaunchedEffect(revision.value) { refresh() }

    fun loadIndex() {
        if (url.isBlank()) {
            message = "先填一个插件源地址，或用上面的「从本地导入插件包」"
            return
        }
        loading = true
        message = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { plugins.repo.index(url.trim()) } }
            loading = false
            result.onSuccess { (name, list) ->
                sourceName = name
                entries = list
                plugins.rememberRepoUrl(url.trim())
                if (list.isEmpty()) message = "这个源里没有插件"
            }.onFailure { message = "加载失败：" + (it.message ?: it::class.java.simpleName) }
        }
    }

    fun install(entry: RepoEntry) {
        installing = entry.id
        message = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { plugins.installFromRepo(entry) } }
            installing = null
            result.onSuccess {
                plugins.prefer(entry.id)
                message = "已安装 ${entry.name} ${entry.version}"
                refresh()
                onChanged()
            }.onFailure { message = "安装失败：" + (it.message ?: it::class.java.simpleName) }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Text(
            "设置",
            style = MaterialTheme.typography.headlineMedium,
            color = palette.text,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 2.dp),
        )
        Text(
            "插件源、音源与下载",
            style = MaterialTheme.typography.bodySmall,
            color = palette.textSecondary,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
        )
        // 分段控件：插件源 / 音源 / 下载设置
        Row(
            Modifier
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 6.dp)
                .background(palette.elevated, RoundedCornerShape(12.dp))
                .padding(3.dp),
        ) {
            listOf("插件源", "音源", "下载设置").forEachIndexed { i, label ->
                val active = tab == i
                Text(
                    label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (active) palette.text else palette.textSecondary,
                    modifier = Modifier
                        .background(
                            if (active) palette.card else Color.Transparent,
                            RoundedCornerShape(10.dp),
                        )
                        .clickableSimple { tab = i }
                        .padding(horizontal = 18.dp, vertical = 7.dp),
                )
            }
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 178.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (tab == 2) item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .codaGlass(palette, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("外观 · 液态玻璃", style = MaterialTheme.typography.bodyMedium, color = palette.text)
                    Text(
                        "实时采样页面内容做磨砂，滚动切片时玻璃里的底色跟着动，不是静态渐变",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        dev.coda.android.ui.theme.GlassMode.entries.forEach { m ->
                            dev.coda.android.ui.components.PillButton(
                                text = m.label,
                                accent = glassModeKey == m.key,
                                onClick = {
                                    glassModeKey = m.key
                                    settings.setGlassMode(m.key)
                                },
                            )
                        }
                    }
                    Text(
                        "不透明度 " + glassAlphaPct + "%",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                    )
                    androidx.compose.material3.Slider(
                        value = glassAlphaPct.toFloat(),
                        onValueChange = {
                            glassAlphaPct = it.toInt()
                            settings.setGlassAlpha(it.toInt())
                        },
                        valueRange = 30f..100f,
                        steps = 69,
                    )
                    Text(
                        "背景模糊 " + glassBlurDp + "dp" +
                            if (glassModeKey == "solid") "（实色模式不模糊）" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                    )
                    androidx.compose.material3.Slider(
                        value = glassBlurDp.toFloat(),
                        onValueChange = {
                            glassBlurDp = it.toInt()
                            settings.setGlassBlur(it.toInt())
                        },
                        valueRange = 0f..60f,
                        steps = 59,
                        enabled = glassModeKey != "solid",
                    )
                }
            }

            if (tab == 2) item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .codaGlass(palette, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("下载位置", style = MaterialTheme.typography.bodyMedium, color = palette.text)
                        Text(
                            folderLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        "选择",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.accent,
                        modifier = Modifier
                            .clickableSimple { onPickFolder() }
                            .padding(6.dp),
                    )
                }
            }

            if (tab == 2) item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .codaGlass(palette, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("音质", style = MaterialTheme.typography.bodyMedium, color = palette.text)
                    Text(
                        "在线播放",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                    )
                    QualityChips(selected = playQ) {
                        playQ = it
                        settings.setPlayQuality(it)
                    }
                    Text(
                        "默认下载",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                    )
                    QualityChips(selected = dlQ) {
                        dlQ = it
                        settings.setDownloadQuality(it)
                    }
                    SettingToggle(
                        title = "取不到就自动降档",
                        subtitle = "会员曲按档位依次往下降，先响起来",
                        checked = autoDown,
                    ) {
                        autoDown = it
                        settings.setAutoDowngrade(it)
                    }
                    SettingToggle(
                        title = "歌词/封面单独建文件夹",
                        subtitle = "按 歌曲 / 歌词 / 封面 分子目录，不再全铺一层",
                        checked = splitFolders,
                    ) {
                        splitFolders = it
                        settings.setSplitFolders(it)
                    }
                    SettingToggle(
                        title = "下载附带封面与歌词",
                        subtitle = "同目录生成同名 .jpg 与 .lrc",
                        checked = sidecars,
                    ) {
                        sidecars = it
                        settings.setSaveSidecars(it)
                    }
                }
            }

            if (tab == 2) item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .codaGlass(palette, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("歌词显示", style = MaterialTheme.typography.bodyMedium, color = palette.text)
                    SettingToggle(
                        title = "状态栏通知歌词",
                        subtitle = "常驻低优先级通知，下拉与锁屏都能看到当前行",
                        checked = statusLyric,
                    ) {
                        statusLyric = it
                        settings.setStatusLyric(it)
                    }
                    SettingToggle(
                        title = "顶部胶囊歌词",
                        subtitle = "状态栏下方浮一条，形似灵动岛；需要悬浮窗权限",
                        checked = islandLyric,
                    ) {
                        islandLyric = it
                        settings.setIslandLyric(it)
                        if (it && !dev.coda.android.player.LyricsHud.canDrawOverlay(context)) {
                            runCatching {
                                context.startActivity(
                                    dev.coda.android.player.LyricsHud.overlaySettingsIntent(context)
                                )
                            }
                        }
                    }
                }
            }

            if (tab == 1) {
                item {
                    SectionHeader(
                        title = "已安装音源",
                        subtitle = "当前：${rows.firstOrNull { it.current }?.name ?: "未选"}",
                        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                    )
                }
                if (rows.isEmpty()) {
                    item {
                        Text(
                            "一个音源都没装。切到「插件源」装一个（推荐酷狗，免登录就能搜）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                }
                items(rows, key = { "src-${it.id}" }) { row ->
                    val enabled = row.enabled
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .codaGlass(palette, RoundedCornerShape(14.dp))
                            // 整行点击=设为当前（停用的先启用），不再挤一个「设为当前」按钮
                            .clickableSimple {
                                if (!enabled) plugins.setEnabled(row.id, true)
                                plugins.prefer(row.id)
                                refresh()
                                onChanged()
                            }
                            .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                row.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (enabled) palette.text else palette.textTertiary,
                            )
                            Text(
                                when {
                                    !enabled -> "已停用 · 点按启用"
                                    row.current -> "当前音源"
                                    else -> "点按切换为此音源"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (row.current) palette.accent else palette.textTertiary,
                            )
                        }
                        dev.coda.android.ui.components.CodaSwitch(
                            checked = enabled,
                            onCheckedChange = {
                                plugins.setEnabled(row.id, it)
                                refresh()
                                onChanged()
                            },
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                        dev.coda.android.ui.components.PillButton(
                            text = "删除",
                            onClick = {
                                plugins.uninstall(row.id)
                                refresh()
                                onChanged()
                            },
                            modifier = Modifier.padding(start = 2.dp),
                        )
                    }
                }
            } else if (tab == 0) {
                item {
                    Column(
                        Modifier.fillMaxWidth()
                            .padding(top = 10.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(palette.card)
                            .padding(14.dp)
                    ) {
                        Text("从本地导入插件包", style = MaterialTheme.typography.bodyMedium, color = palette.text)
                        Text(
                            "选一个 .json 插件包（可含多个插件），装进本机，不联网也能装。",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        Text(
                            "选择文件",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.accent,
                            modifier = Modifier
                                .padding(top = 8.dp)
                                .clickableSimple {
                                    runCatching {
                                        pickBundle.launch(arrayOf("application/json", "text/plain", "*/*"))
                                    }
                                }
                                .padding(vertical = 6.dp),
                        )
                        importMsg?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (it.startsWith("导入失败")) palette.danger else palette.textSecondary,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }
                item {
                    TextField(
                        value = url,
                        onValueChange = { url = it },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        placeholder = { Text("插件源地址（index.json）", color = palette.textTertiary) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = TextFieldDefaults.colors(
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            focusedContainerColor = palette.card,
                            unfocusedContainerColor = palette.card,
                            focusedTextColor = palette.text,
                            unfocusedTextColor = palette.text,
                        ),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                        Text(
                            "加载",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (loading) palette.textTertiary else palette.accent,
                            modifier = Modifier
                                .clickableSimple { if (!loading) loadIndex() }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        if (loading) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.6.dp, color = palette.accent)
                        Spacer(Modifier.width(8.dp))
                        if (sourceName.isNotEmpty()) {
                            Text(
                                "$sourceName · ${entries.size} 个",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary,
                            )
                        }
                        Box(Modifier.weight(1f))
                        if (entries.isNotEmpty()) {
                            Text(
                                if (installing == "__all__") "安装中…" else "全部安装",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (installing == null) palette.accent else palette.textTertiary,
                                modifier = Modifier
                                    .clickableSimple {
                                        if (installing == null) {
                                            installing = "__all__"
                                            scope.launch {
                                                var failed = 0
                                                for (e in entries) {
                                                    val r = withContext(Dispatchers.IO) {
                                                        runCatching { plugins.installFromRepo(e) }
                                                    }
                                                    if (r.isSuccess) plugins.prefer(e.id) else failed++
                                                }
                                                installing = null
                                                message = if (failed == 0) "全部装好了" else "有 $failed 个装失败"
                                                refresh()
                                                onChanged()
                                            }
                                        }
                                    }
                                    .padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
                            )
                        }
                    }
                }

                items(entries, key = { "repo-${it.id}" }) { entry ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .codaGlass(palette, RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(entry.name, style = MaterialTheme.typography.bodyLarge, color = palette.text)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "v${entry.version}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textTertiary,
                                )
                                if (currentSource == entry.id) {
                                    Spacer(Modifier.width(6.dp))
                                    Text("当前", style = MaterialTheme.typography.bodySmall, color = palette.accent)
                                }
                            }
                            if (entry.login.isNotEmpty()) {
                                Row(
                                    Modifier.padding(top = 3.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    entry.login.forEach { kind ->
                                        Text(
                                            when (kind) {
                                                "qr" -> "扫码"
                                                "sms" -> "验证码"
                                                "web" -> "网页"
                                                else -> kind
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.textSecondary,
                                            modifier = Modifier
                                                .background(palette.card, RoundedCornerShape(6.dp))
                                                .padding(horizontal = 5.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                            }
                            Text(
                                entry.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        if (installing == entry.id) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = palette.accent)
                        } else {
                            Text(
                                if (entry.id in installed) "重装" else "安装",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.accent,
                                modifier = Modifier
                                    .clickableSimple { if (installing == null) install(entry) }
                                    .padding(8.dp),
                            )
                        }
                    }
                }
            }

            message?.let { msg ->
                item {
                    Text(
                        msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.elevated, RoundedCornerShape(10.dp))
                            .padding(10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun QualityChips(selected: String, onSelect: (String) -> Unit) {
    val palette = CodaStyle.palette
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        dev.coda.android.data.CodaSettings.options.forEach { (id, label) ->
            val active = id == selected
            Text(
                label,
                style = MaterialTheme.typography.bodySmall,
                color = if (active) palette.background else palette.textSecondary,
                modifier = Modifier
                    .background(
                        if (active) palette.accent else palette.elevated,
                        RoundedCornerShape(8.dp),
                    )
                    .clickableSimple { onSelect(id) }
                    .padding(horizontal = 9.dp, vertical = 5.dp),
            )
        }
    }
}

@Composable
private fun SettingToggle(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    dev.coda.android.ui.components.SettingRow(
        title = title,
        subtitle = subtitle,
        checked = checked,
        onCheckedChange = onToggle,
    )
}
