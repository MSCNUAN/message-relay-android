package io.github.messagerelay

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun DebugExport() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val snapshot = report
        if (uri != null && snapshot != null) scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                        it.write(snapshot.toByteArray(Charsets.UTF_8))
                    }
                }
                feedback = "诊断报告已保存"
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { feedback = "保存失败，请重新选择位置" }
            finally { busy = false }
        }
    }
    OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !busy, onClick = {
        feedback = ""
        busy = true
        scope.launch {
            try {
                report = withContext(Dispatchers.IO) {
                    val rows = RelayDatabase.get(context).relayDao().debugRecords()
                    DebugReport.render(BuildConfig.VERSION_NAME, Build.VERSION.SDK_INT,
                        context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context),
                        context.checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED,
                        rows, System.currentTimeMillis(), RelayEngine.smsTraceSnapshot())
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { feedback = "生成报告失败，请重试" }
            finally { busy = false }
        }
    }) { Text("Debug 导出") }
    if (report == null && feedback.isNotEmpty()) Text(feedback)
    report?.let { snapshot ->
        AlertDialog(onDismissRequest = { if (!busy) report = null },
            title = { Text("诊断报告预览") },
            text = { Column {
                Text(snapshot, Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()))
                if (feedback.isNotEmpty()) Text(feedback)
            } },
            dismissButton = { TextButton(enabled = !busy, onClick = { report = null }) { Text("关闭") } },
            confirmButton = {
                Row {
                    TextButton(enabled = !busy, onClick = {
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("诊断报告", snapshot))
                        feedback = "已复制诊断报告"
                    }) { Text("复制") }
                    TextButton(enabled = !busy, onClick = { save.launch("消息接力-debug.txt") }) { Text("保存为 TXT") }
                }
            })
    }
}
