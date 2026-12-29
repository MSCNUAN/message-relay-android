package io.github.messagerelay

import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChannelUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private fun tap(label: String) = ui.onNodeWithText(label).performScrollTo().performClick()
    private fun field(i: Int) = ui.onAllNodes(hasSetTextAction())[i]

    @Test fun onboardingTutorialTracksSelection() {
        val activity = ui.activity
        ui.runOnUiThread {
            activity.setContent { MaterialTheme { Onboarding({}, AppSettingsRepository(activity), LightUi) } }
        }
        tap("继续")
        ui.waitUntil(5000) { ui.onAllNodes(isToggleable()).fetchSemanticsNodes().isNotEmpty() }
        ui.onAllNodes(isToggleable()).onFirst().performScrollTo().performClick()
        tap("继续")
        ui.onNodeWithText("查看 Bark 使用教程 ↗").assertExists()
        tap("飞书")
        ui.onNodeWithText("如何自己搭建飞书推送机器人 ↗").assertExists()
        tap("钉钉")
        ui.onNodeWithText("查看 Bark 使用教程 ↗").assertDoesNotExist()
        ui.onNodeWithText("如何自己搭建飞书推送机器人 ↗").assertDoesNotExist()
    }

    @Test fun distinctDraftsSurviveSwitchAndEditPersistsById() {
        val context = ui.activity.applicationContext
        val store = SecureStore(context)
        val repository = AppSettingsRepository(context)
        val old = store.get("channels")
        val settings = runBlocking { repository.current() }
        val fixture = ChannelConfig("bark", "https://example.invalid/first", id = "qa1", name = "测试设备", boundAppPackages = "qa.app")
        val second = ChannelConfig("bark", "https://example.invalid/second", id = "qa2", name = "设备二")
        try {
            store.put("channels", ChannelSender.serialize(listOf(fixture, second)))
            runBlocking {
                repository.setPrimaryChannelId("qa1")
                repository.setOnboardingComplete(true)
            }
            ui.waitUntil(5000) { ui.onAllNodesWithText("设置").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("设置").performClick()
            tap("推送渠道")
            field(1).performTextReplacement("https://example.invalid/edited")
            tap("飞书")
            ui.onNodeWithText("https://example.invalid/edited").assertDoesNotExist()
            field(1).performTextReplacement("https://example.invalid/feishu")
            tap("钉钉")
            ui.onAllNodesWithText("教程", substring = true).assertCountEquals(0)
            tap("Bark")
            field(1).assertTextContains("https://example.invalid/edited")
            tap("保存渠道")
            ui.onNodeWithText("渠道保存成功").assertExists()
            ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }
            tap("推送渠道")
            field(1).assertTextContains("https://example.invalid/edited")
            val saved = ChannelSender.parse(requireNotNull(store.get("channels")))
            assertEquals(listOf(fixture.copy(url = "https://example.invalid/edited"), second), saved)
        } finally {
            store.put("channels", old ?: "[]")
            runBlocking {
                repository.setPrimaryChannelId(settings.primaryChannelId)
                repository.setOnboardingComplete(settings.onboardingComplete)
            }
        }
    }
}
