package dev.coda.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.coda.android.data.PlaylistEntity
import dev.coda.android.ui.theme.CodaStyle
import dev.coda.android.ui.theme.codaGlass

/** 加入歌单：列出已有歌单，也可以在下面直接新建一个并加入。 */
@Composable
fun AddToPlaylistDialog(
    playlists: List<PlaylistEntity>,
    count: Int,
    onDismiss: () -> Unit,
    onPick: (PlaylistEntity) -> Unit,
    onCreate: (String) -> Unit,
) {
    val palette = CodaStyle.palette
    var name by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .codaGlass(palette, RoundedCornerShape(22.dp))
                .padding(18.dp),
        ) {
            Text("加入歌单", style = MaterialTheme.typography.titleMedium, color = palette.text)
            Spacer(Modifier.height(4.dp))
            Text("已选 $count 首", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
            Spacer(Modifier.height(12.dp))

            if (playlists.isEmpty()) {
                Text(
                    "还没有歌单，下面建一个",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textTertiary,
                )
            } else {
                LazyColumn(Modifier.heightIn(max = 240.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(playlists, key = { it.id }) { playlist ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(palette.elevated, RoundedCornerShape(12.dp))
                                .clickableSimpleG { onPick(playlist) }
                                .padding(horizontal = 12.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(playlist.name, style = MaterialTheme.typography.bodyMedium, color = palette.text)
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            TextField(
                value = name,
                onValueChange = { name = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("新歌单名称", color = palette.textTertiary) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = palette.elevated,
                    unfocusedContainerColor = palette.elevated,
                    focusedTextColor = palette.text,
                    unfocusedTextColor = palette.text,
                ),
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Text(
                    "取消",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary,
                    modifier = Modifier
                        .padding(8.dp)
                        .clickableSimpleG { onDismiss() },
                )
                Text(
                    "新建并加入",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (name.isBlank()) palette.textTertiary else palette.accent,
                    modifier = Modifier
                        .padding(8.dp)
                        .clickableSimpleG { if (name.isNotBlank()) onCreate(name.trim()) },
                )
            }
        }
    }
}

/** 只建歌单。 */
@Composable
fun CreatePlaylistDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    val palette = CodaStyle.palette
    var name by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .codaGlass(palette, RoundedCornerShape(22.dp))
                .padding(18.dp),
        ) {
            Text("新建歌单", style = MaterialTheme.typography.titleMedium, color = palette.text)
            Spacer(Modifier.height(12.dp))
            TextField(
                value = name,
                onValueChange = { name = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("名称", color = palette.textTertiary) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = palette.elevated,
                    unfocusedContainerColor = palette.elevated,
                    focusedTextColor = palette.text,
                    unfocusedTextColor = palette.text,
                ),
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Text(
                    "取消",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(8.dp).clickableSimpleG { onDismiss() },
                )
                Text(
                    "创建",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (name.isBlank()) palette.textTertiary else palette.accent,
                    modifier = Modifier.padding(8.dp).clickableSimpleG { if (name.isNotBlank()) onCreate(name.trim()) },
                )
            }
        }
    }
}

@Composable
private fun Modifier.clickableSimpleG(onClick: () -> Unit): Modifier {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    return this.then(
        Modifier.clickable(
            interactionSource = interaction,
            indication = null,
            onClick = onClick,
        )
    )
}
