package dev.coda.android.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.coda.android.data.DownloadCenter
import dev.coda.android.data.DownloadEntity
import dev.coda.android.data.Downloader
import dev.coda.android.data.LibraryRepository
import dev.coda.android.ui.components.CoverThumb
import dev.coda.android.ui.components.EmptyState
import dev.coda.android.ui.components.SectionHeader
import dev.coda.android.ui.theme.CodaStyle
import dev.coda.android.ui.theme.codaGlass
import kotlinx.coroutines.launch

/**
 * 下载管理：上半是正在跑的队列（进度 / 失败重试 / 移除），
 * 下半是已完成的台账（来自 Room，可单条删除或清空记录）。
 * 清空只删记录不删文件，避免误操作把音频搞丢。
 */
@Composable
fun DownloadsScreen(
    library: LibraryRepository,
    downloader: Downloader,
    center: DownloadCenter,
) {
    val palette = CodaStyle.palette
    val scope = rememberCoroutineScope()
    val tasks by center.tasks.collectAsStateWithLifecycle()
    val done by library.downloads.collectAsStateWithLifecycle(initialValue = emptyList<DownloadEntity>())
    val active = remember(tasks) { tasks.filter { it.state != DownloadCenter.State.DONE } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 178.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item {
            SectionHeader(
                title = "下载",
                subtitle = "保存到 ${downloader.folderLabel()}",
                modifier = Modifier.padding(bottom = 6.dp),
            ) {
                if (done.isNotEmpty()) {
                    Text(
                        "清空记录",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.danger,
                        modifier = Modifier
                            .clickableSimple { scope.launch { library.clearDownloads() } }
                            .padding(6.dp),
                    )
                }
            }
        }

        if (active.isNotEmpty()) {
            item {
                Text(
                    "进行中 ${active.count { it.state == DownloadCenter.State.RUNNING || it.state == DownloadCenter.State.PENDING }}",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
            items(active, key = { "task-${it.trackKey}" }) { task ->
                val progress by animateFloatAsState(task.progress, label = "dl")
                Row(
                    Modifier
                        .fillMaxWidth()
                        .codaGlass(palette, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverThumb(task.coverUrl, size = 40, corner = 8)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            task.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.text,
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(4.dp))
                        when (task.state) {
                            DownloadCenter.State.FAILED -> Text(
                                task.message ?: "失败",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.danger,
                                maxLines = 2,
                            )
                            DownloadCenter.State.RUNNING -> Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = palette.accent,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "${(progress * 100).toInt()}%",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary,
                                )
                            }
                            else -> Text(
                                "排队中",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textTertiary,
                            )
                        }
                    }
                    if (task.state == DownloadCenter.State.FAILED) {
                        Text(
                            "重试",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.accent,
                            modifier = Modifier
                                .clickableSimple { center.retry(task.trackKey) }
                                .padding(6.dp),
                        )
                    }
                    Text(
                        "移除",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textTertiary,
                        modifier = Modifier
                            .clickableSimple {
                                if (task.state == DownloadCenter.State.DONE) center.clearFinished()
                                else center.remove(task.trackKey)
                            }
                            .padding(6.dp),
                    )
                }
            }
        }

        item {
            Text(
                "已完成 ${done.size}",
                style = MaterialTheme.typography.labelLarge,
                color = palette.textSecondary,
                modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
            )
        }

        if (done.isEmpty()) {
            item {
                EmptyState(
                    title = "还没有下载",
                    hint = "首页或歌单里长按歌曲 → 多选 → 下载。目录可在「音源」页更换。",
                )
            }
        }

        items(done, key = { "done-${it.trackKey}" }) { item ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .codaGlass(palette, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverThumb(item.coverUrl, size = 40, corner = 8)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        item.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.text,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "${item.artist.ifBlank { item.source }} · ${item.sizeLabel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                        maxLines = 1,
                    )
                    Text(
                        item.fileName,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textTertiary,
                        maxLines = 1,
                    )
                }
                Text(
                    "删除",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.danger,
                    modifier = Modifier
                        .clickableSimple { scope.launch { library.deleteDownload(item.trackKey) } }
                        .padding(6.dp),
                )
            }
        }
    }
}
