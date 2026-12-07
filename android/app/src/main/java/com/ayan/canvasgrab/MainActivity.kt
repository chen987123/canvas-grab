package com.ayan.canvasgrab

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ayan.canvasgrab.data.CrashLog
import com.ayan.canvasgrab.data.DownloadStore
import com.ayan.canvasgrab.data.JobState
import com.ayan.canvasgrab.data.LegalStore
import com.ayan.canvasgrab.ui.GrabTheme
import com.ayan.canvasgrab.ui.HomeScreen
import com.ayan.canvasgrab.ui.LegalScreen

class MainActivity : ComponentActivity() {

    private val vm: HomeViewModel by viewModels()

    /** 上一次异常文本；非空时界面上直接显示，省得用户再去翻文件。 */
    private val diagnostics = mutableStateOf<String?>(null)

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@registerForActivityResult
        // 不持久化的话，重启后这个目录就写不进去了
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { contentResolver.takePersistableUriPermission(uri, flags) }
        vm.updateTreeUri(uri.toString())
    }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleShare(intent)
        requestNotificationPermission()

        setContent {
            GrabTheme {
                // 首次启动必须先过合规声明页：不是免责，是把「标识义务随水印转移」讲清楚
                var accepted by remember { mutableStateOf(LegalStore.accepted(this@MainActivity)) }
                if (!accepted) {
                    LegalScreen(
                        onAccept = {
                            LegalStore.accept(this@MainActivity)
                            accepted = true
                        },
                        onDecline = { finish() },
                    )
                    return@GrabTheme
                }

                val current by DownloadStore.job.collectAsStateWithLifecycle()

                // 任务失败时立刻把落盘的堆栈读出来，不用等下次启动
                LaunchedEffect(current?.id, current?.state) {
                    if (current?.state == JobState.FAILED) {
                        diagnostics.value = CrashLog.read(this@MainActivity)
                    }
                }
                HomeScreen(
                    tab = vm.tab,
                    onTabChange = vm::selectTab,
                    links = vm.links,
                    onLinksChange = vm::updateLinks,
                    dirLabel = vm.dirLabel,
                    onPickFolder = { pickFolder.launch(null) },
                    onResetFolder = { vm.updateTreeUri(null) },
                    // 只显示当前 tab 那类任务的结果，切 tab 不会串台
                    job = current?.takeIf { it.kind == vm.tab },
                    running = current?.running == true,
                    onStart = {
                        vm.start(applicationContext)?.let { message ->
                            Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onOpenFile = ::openFile,
                    onOpenFolder = ::openDownloadsFolder,
                    diagnostics = diagnostics.value,
                    onClearDiagnostics = {
                        CrashLog.clear(this)
                        diagnostics.value = null
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShare(intent)
    }

    override fun onResume() {
        super.onResume()
        // 服务里出错时进程可能已经死过一次，回到前台先把落盘的堆栈读出来
        diagnostics.value = CrashLog.read(this)
    }

    /** 豆老师「分享 → 本应用」或点开 thread 链接时，直接把链接填进来。 */
    private fun handleShare(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                    ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
                if (!text.isNullOrBlank()) vm.appendLinks(text)
            }
            Intent.ACTION_VIEW -> intent.dataString?.let { vm.appendLinks(it) }
            else -> Unit
        }
    }

    private fun openFile(uri: Uri) {
        // 图片和视频共用这个入口，类型按 MediaStore 里记的来
        val mime = runCatching { contentResolver.getType(uri) }.getOrNull() ?: "*/*"
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (runCatching { startActivity(view); true }.getOrDefault(false)) return
        Toast.makeText(this, "没有能打开这个文件的应用", Toast.LENGTH_SHORT).show()
    }

    private fun openDownloadsFolder() {
        val folder = Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload")
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(folder, "vnd.android.document/directory")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (runCatching { startActivity(view); true }.getOrDefault(false)) return
        Toast.makeText(this, "请到系统「文件」App 的 下载/无水印 目录查看", Toast.LENGTH_LONG).show()
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
