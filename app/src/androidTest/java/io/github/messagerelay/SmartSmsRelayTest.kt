package io.github.messagerelay

import android.content.Intent
import android.os.SystemClock
import android.provider.Telephony
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SmartSmsRelayTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val pkg = "com.android.mms"

    @Test fun acceptedBroadcastProducesOnlyTheOriginalRecord() = verifyRelay("测试甲", "")

    @Test fun filteredBroadcastLeavesEligibleSmartNoticeDeliverable() = verifyRelay("测试乙", "验证码")

    @Test fun notificationFirstWaitsForOriginalRecord() = verifyRelay("测试丙", "", noticeFirst = true)

    private fun verifyRelay(brand: String, include: String, noticeFirst: Boolean = false) = runBlocking {
        val dao = RelayDatabase.get(context).relayDao()
        val secure = SecureStore(context)
        // The integration fixture uses an empty app and the real worker without a network destination.
        assumeTrue(dao.allRules().isEmpty() && secure.get("channels").orEmpty() in setOf("", "[]") &&
            secure.get("relay_url").isNullOrBlank())
        val work = WorkManager.getInstance(context)
        fun workerCount() = work.getWorkInfosByTag(RelayWorker::class.java.name).get().size
        val before = workerCount()
        val raw = "【$brand】登录动态码为 123456"
        val notice = RelayMessage(pkg, "信息", brand, "验证码 123456", System.currentTimeMillis())
        val decision = requireNotNull(SmsMessageParser.fromIntent(context, smsIntent(raw)))
        assertEquals("10690001", decision.sender)
        assertEquals(raw, decision.rawBody)
        dao.saveRule(RuleEntity(pkg, "信息", includes = include))
        try {
            suspend fun postNotice() = RelayEngine.processNotification(context, notice, SystemClock.elapsedRealtime())
            if (noticeFirst) {
                val pending = launch(start = CoroutineStart.UNDISPATCHED) { postNotice() }
                RelayEngine.processSmsEvent(context, decision.copy(receivedAt = SystemClock.elapsedRealtime()))
                pending.join()
            } else {
                RelayEngine.processSmsEvent(context, decision)
                postNotice()
            }
            val records = withTimeout(20_000) {
                dao.records().first { rows ->
                    rows.any { it.status == "未配置渠道" && (it.title == brand || raw in it.body) }
                }
            }.filter { it.title == brand || raw in it.body }
            assertEquals(before + 1, workerCount())
            val delivered = records.single { it.status == "未配置渠道" }
            if (include.isEmpty()) {
                assertEquals(1, records.size)
                assertEquals(decision.sender, delivered.title)
                assertTrue("短信正文：$raw" in delivered.body)
                assertTrue("SIM：" in delivered.body)
            } else {
                assertEquals(1, records.count { it.status == "已过滤" })
                assertEquals(brand, delivered.title)
                assertEquals(notice.body, delivered.body)
            }
        } finally {
            dao.deleteRule(pkg)
            dao.records().first().filter { it.title == brand || raw in it.body }.forEach { dao.deleteRecord(it.id) }
        }
    }

    private fun smsIntent(text: String): Intent {
        val body = text.toByteArray(Charsets.UTF_16BE)
        // Single-part 3GPP SMS-DELIVER, eight-digit domestic address, UCS-2 payload.
        val header = byteArrayOf(0, 0, 8, 0x81.toByte(), 0x01, 0x96.toByte(), 0x00, 0x10,
            0, 8, 0x62, 0x10, 0x10, 0, 0, 0, 0, body.size.toByte())
        return Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION)
            .putExtra("format", "3gpp")
            .putExtra("pdus", arrayOf(header + body))
    }
}
