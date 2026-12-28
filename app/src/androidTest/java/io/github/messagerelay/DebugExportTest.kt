package io.github.messagerelay

import android.content.ClipboardManager
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.app.ActivityOptionsCompat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class DebugExportTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun exportOpensFromBottomOfSettings() {
        val settings = AppSettingsRepository(ui.activity.applicationContext)
        val old = runBlocking { settings.current().onboardingComplete }
        try {
            runBlocking { settings.setOnboardingComplete(true) }
            ui.waitUntil(10000) { ui.onAllNodesWithText("设置").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("设置").performClick()
            ui.onNodeWithText("Debug 导出").performScrollTo().performClick()
            ui.waitUntil(5000) { ui.onAllNodesWithText("诊断报告预览").fetchSemanticsNodes().isNotEmpty() }
        } finally { runBlocking { settings.setOnboardingComplete(old) } }
    }

    @Test fun previewIsTheSnapshotCopiedAndWrittenEvenAfterCancelOrWriteFailure() {
        val activity = ui.activity
        val dao = RelayDatabase.get(activity).relayDao()
        val marker = "fixture-private-123456"
        val start = System.currentTimeMillis()
        val output = File.createTempFile("debug-test", ".txt", activity.cacheDir)
        var target: Uri? = null
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                    dispatchResult(requestCode, target)
                }
            }
        }
        try {
            runBlocking {
                repeat(21) { i ->
                    dao.addRecord(DeliveryRecord(app = marker, title = marker, body = marker, status = "成功",
                        channelResults = """[{"type":"bark","channel":"$marker","error":"$marker","httpStatus":${200+i}}]""", createdAt = start + 1))
                }
            }
            ui.runOnUiThread { activity.setContent { CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) { DebugExport() } } }
            ui.onNodeWithText("Debug 导出").performClick()
            val preview = hasText("消息接力诊断报告", substring = true)
            ui.waitUntil(5000) { ui.onAllNodes(preview).fetchSemanticsNodes().isNotEmpty() }
            val snapshot = ui.onNode(preview).fetchSemanticsNode().config[SemanticsProperties.Text].single().text
            assertFalse(marker in snapshot)
            assertFalse("HTTP 200" in snapshot)
            assertTrue("HTTP 220" in snapshot)
            assertTrue(snapshot.indexOf("HTTP 220") < snapshot.indexOf("HTTP 219"))
            runBlocking { dao.addRecord(DeliveryRecord(app = marker, title = marker, status = "已过滤", createdAt = start + 2)) }
            ui.onNodeWithText("复制").performClick()
            ui.runOnIdle {
                assertEquals(snapshot, activity.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text.toString())
            }
            val save = ui.onNodeWithText("保存为 TXT")
            save.performClick() // User cancelled.
            ui.onNodeWithText(snapshot).assertExists()
            target = Uri.fromFile(activity.cacheDir) // A directory cannot be written as a document.
            save.performClick()
            ui.waitUntil(5000) { ui.onAllNodes(hasText("保存为 TXT") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            target = Uri.fromFile(output)
            save.performClick()
            ui.waitUntil(5000) { output.readText() == snapshot }
            ui.onNodeWithText("关闭").performClick()
            ui.onNodeWithText("Debug 导出").performClick()
            ui.waitUntil(5000) { ui.onAllNodes(hasText("已过滤", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        } finally {
            output.delete()
            runBlocking { dao.records().first().filter { it.app == marker && it.createdAt in start..start+2 }.forEach { dao.deleteRecord(it.id) } }
        }
    }
}
