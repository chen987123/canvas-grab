package com.ayan.canvasgrab.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ayan.canvasgrab.data.DownloadItem
import com.ayan.canvasgrab.data.DownloadJob
import com.ayan.canvasgrab.data.DownloadKind
import com.ayan.canvasgrab.data.ItemStatus
import com.ayan.canvasgrab.data.JobState
import java.util.Locale

private val DONE_GREEN = Color(0xFF16A34A)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    tab: DownloadKind,
    onTabChange: (DownloadKind) -> Unit,
    links: String,
    onLinksChange: (String) -> Unit,
    dirLabel: String,
    onPickFolder: () -> Unit,
    onResetFolder: () -> Unit,
    job: DownloadJob?,
    running: Boolean,
    onStart: () -> Unit,
    onOpenFile: (Uri) -> Unit,
    onOpenFolder: () -> Unit,
    diagnostics: String?,
    onClearDiagnostics: () -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Text("无水印下载", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "分享链接 → 直取 CDN 原文件",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                )
                TabRow(
                    selectedTabIndex = if (tab == DownloadKind.IMAGE) 1 else 0,
                    containerColor = MaterialTheme.colorScheme.background,
                ) {
                    Tab(
                        selected = tab == DownloadKind.VIDEO,
                        onClick = { onTabChange(DownloadKind.VIDEO) },
                        text = { Text("视频下载") },
                    )
                    Tab(
                        selected = tab == DownloadKind.IMAGE,
                        onClick = { onTabChange(DownloadKind.IMAGE) },
                        text = { Text("图片下载") },
                    )
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LinkCard(tab, links, onLinksChange, running, onStart)
            TargetCard(dirLabel, onPickFolder, onResetFolder, onOpenFolder)
            if (job != null) JobCard(job, onOpenFile)
            if (!diagnostics.isNullOrBlank()) DiagnosticsCard(diagnostics, onClearDiagnostics)
            Text(
                "不需要登录，也不会用带水印版本凑数。仅适用于本人创作或已授权素材。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 28.dp),
            )
        }
    }
}

@Composable
private fun SectionCard(content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun LinkCard(
    tab: DownloadKind,
    links: String,
    onLinksChange: (String) -> Unit,
    running: Boolean,
    onStart: () -> Unit,
) {
    val isImage = tab == DownloadKind.IMAGE
    SectionCard {
        Text(
            if (isImage) "图片分享链接" else "视频分享链接",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = links,
            onValueChange = onLinksChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 132.dp),
            enabled = !running,
            textStyle = MaterialTheme.typography.bodySmall,
            shape = RoundedCornerShape(12.dp),
            placeholder = {
                Text(
                    if (isImage) {
                        "doubao.com/thread/… 或 dola.com/thread/…\n粘贴含图片的分享链接，可一次多条"
                    } else {
                        "doubao.com/thread/… 或 dola.com/thread/…\n可一次贴多条，每行一条"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            },
        )
        Button(
            onClick = onStart,
            enabled = !running && links.isNotBlank(),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(
                when {
                    running -> "任务进行中…"
                    isImage -> "开始下载图片"
                    else -> "开始下载视频"
                }
            )
        }
    }
}

@Composable
private fun TargetCard(
    dirLabel: String,
    onPickFolder: () -> Unit,
    onResetFolder: () -> Unit,
    onOpenFolder: () -> Unit,
) {
    SectionCard {
        Text(
            "保存位置",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                dirLabel,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = onOpenFolder) { Text("打开") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = onPickFolder,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
            ) { Text("选择文件夹") }
            OutlinedButton(
                onClick = onResetFolder,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
            ) { Text("恢复默认") }
        }
    }
}

/** 异常日志默认收起，只有真出问题的人才需要展开。 */
@Composable
private fun DiagnosticsCard(text: String, onClear: () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "上次异常",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "收起" else "展开")
            }
        }
        if (expanded) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = {
                    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    manager?.setPrimaryClip(ClipData.newPlainText("canvas-crash", text))
                    Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                }) { Text("复制") }
                TextButton(onClick = onClear) { Text("清空") }
            }
            Text(
                text,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 240.dp)
                    .verticalScroll(rememberScrollState()),
            )
        }
    }
}

@Composable
private fun JobCard(job: DownloadJob, onOpenFile: (Uri) -> Unit) {
    SectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stateText(job),
                style = MaterialTheme.typography.labelLarge,
                color = if (job.state == JobState.FAILED) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                "${job.items.size} ${job.unit}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        job.items.forEachIndexed { index, item ->
            ItemRow(index, item, onOpenFile)
        }

        if (job.warnings.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    job.warnings.joinToString("\n"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(10.dp),
                )
            }
        }

        job.message?.let { message ->
            Surface(
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(10.dp),
                )
            }
        }
    }
}

@Composable
private fun ItemRow(index: Int, item: DownloadItem, onOpenFile: (Uri) -> Unit) {
    val doneUri = if (item.status == ItemStatus.DONE) item.uri else null
    Row(verticalAlignment = Alignment.Top) {
        Box(
            modifier = Modifier
                .padding(top = 6.dp)
                .size(8.dp)
                .background(statusColor(item.status), CircleShape),
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                "${statusLabel(item.status)} ${index + 1}. ${item.name}",
                style = MaterialTheme.typography.bodySmall,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            when (item.status) {
                ItemStatus.SAVING -> {
                    val total = item.total
                    if (total > 0) {
                        LinearProgressIndicator(
                            progress = { (item.bytes.toFloat() / total).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                        )
                        Text(
                            "${formatSize(item.bytes)} / ${formatSize(total)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                        )
                        Text(
                            formatSize(item.bytes),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                ItemStatus.DONE -> Text(
                    item.path.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ItemStatus.FAILED -> Text(
                    item.error ?: "下载失败",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
                ItemStatus.QUEUED -> Unit
            }
        }
        if (doneUri != null) {
            TextButton(onClick = { onOpenFile(doneUri) }) { Text("打开") }
        }
    }
}

@Composable
private fun statusColor(status: ItemStatus): Color = when (status) {
    ItemStatus.QUEUED -> MaterialTheme.colorScheme.outline
    ItemStatus.SAVING -> MaterialTheme.colorScheme.primary
    ItemStatus.DONE -> DONE_GREEN
    ItemStatus.FAILED -> MaterialTheme.colorScheme.error
}

private fun statusLabel(status: ItemStatus): String = when (status) {
    ItemStatus.QUEUED -> "[等待]"
    ItemStatus.SAVING -> "[下载中]"
    ItemStatus.DONE -> "[完成]"
    ItemStatus.FAILED -> "[失败]"
}

private fun stateText(job: DownloadJob): String = when (job.state) {
    JobState.PARSING -> "正在解析…"
    JobState.DOWNLOADING -> "正在下载 ${job.finishedCount}/${job.items.size}"
    JobState.DONE -> "已完成"
    JobState.FAILED -> "失败"
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f GB", bytes / 1024.0 / 1024 / 1024)
    bytes >= 1024L * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024)
    bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}
