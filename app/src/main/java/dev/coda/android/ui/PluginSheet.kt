package dev.coda.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.coda.android.plugin.PluginManager
import dev.coda.android.plugin.RepoEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 插件源面板：填源地址 → 列插件 → 一键装。
 *
 * 默认指向社区源（网易云/QQ/酷狗/酷我/咪咕/汽水…）。安装走
 * 下载 → sha256 校验 → 解包 → 启动，和 Coda 的 .codaplugin 包格式一致。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginSheet(
    plugins: PluginManager,
    folderLabel: String,
    onPickFolder: () -> Unit,
    onDismiss: () -> Unit,
    onInstalled: () -> Unit,
    showRepo: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var url by remember {
        mutableStateOf(
            plugins.savedRepoUrl()
        )
    }
    var sourceName by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<RepoEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var installing by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var installed by remember { mutableStateOf(plugins.installedIds()) }
    var currentSource by remember { mutableStateOf(plugins.currentSourceId()) }
    var sources by remember { mutableStateOf(plugins.installedSources()) }

    fun loadIndex() {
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
                installed = plugins.installedIds()
                sources = plugins.installedSources()
                message = "已安装 ${entry.name} ${entry.version}"
                plugins.prefer(entry.id)
                currentSource = entry.id
                onInstalled()
            }.onFailure { message = "安装失败：" + (it.message ?: it::class.java.simpleName) }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
            Text("插件源", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(4.dp))
            Text(
                "插件没有独立界面：装好之后它就是音源，回首页会自动出榜单，也可以直接搜索。" +
                    "多个音源时可在下面切换。插件取流来自各音乐平台，请仅自用。",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF8A8A8E),
            )
            Spacer(Modifier.height(12.dp))

            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFF7F7F9), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("下载位置", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        folderLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF8A8A8E),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    "选择文件夹",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF5E5CE6),
                    modifier = Modifier.clickable { onPickFolder() }.padding(6.dp),
                )
            }
            Spacer(Modifier.height(12.dp))

            if (sources.isNotEmpty()) {
                Text("已安装音源", style = MaterialTheme.typography.labelLarge, color = Color(0xFF8A8A8E))
                Spacer(Modifier.height(6.dp))
                sources.forEach { (id, name) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .background(Color(0xFFF7F7F9), RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        if (currentSource == id) {
                            Text("当前", style = MaterialTheme.typography.bodySmall, color = Color(0xFF5E5CE6))
                        } else {
                            Text(
                                "设为当前",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF5E5CE6),
                                modifier = Modifier
                                    .clickable {
                                        plugins.prefer(id)
                                        currentSource = id
                                        onInstalled()
                                    }
                                    .padding(6.dp),
                            )
                        }
                        Text(
                            "删除",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFB0B0B5),
                            modifier = Modifier
                                .clickable {
                                    plugins.uninstall(id)
                                    sources = plugins.installedSources()
                                    currentSource = plugins.currentSourceId()
                                    message = "已删除 $name"
                                    onInstalled()
                                }
                                .padding(6.dp),
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            if (showRepo) {
            TextField(
                value = url,
                onValueChange = { url = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("插件源地址（index.json）") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = Color(0xFFF2F2F7),
                    unfocusedContainerColor = Color(0xFFF2F2F7),
                ),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { loadIndex() }, enabled = !loading) { Text("加载") }
                if (loading) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.6.dp)
                Spacer(Modifier.width(4.dp))
                if (sourceName.isNotEmpty()) {
                    Text(
                        "$sourceName · ${entries.size} 个",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF8A8A8E),
                    )
                }
            }

            }

            message?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = Color(0xFF6B6B70))
                Spacer(Modifier.height(6.dp))
            }

            if (showRepo) LazyColumn(Modifier.height(420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(entries, key = { it.id }) { entry ->
                    val isInstalled = installed.contains(entry.id)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(Color(0xFFF7F7F9), RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(entry.name, style = MaterialTheme.typography.bodyLarge)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "v${entry.version}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFB0B0B5),
                                )
                                if (currentSource == entry.id) {
                                    Spacer(Modifier.width(6.dp))
                                    Text("当前音源", style = MaterialTheme.typography.bodySmall, color = Color(0xFF5E5CE6))
                                }
                            }
                            Text(
                                entry.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF8A8A8E),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Box(contentAlignment = Alignment.Center) {
                            if (installing == entry.id) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Text(
                                    if (isInstalled) "重装" else "安装",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF5E5CE6),
                                    modifier = Modifier
                                        .clickable(enabled = installing == null) { install(entry) }
                                        .padding(8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
