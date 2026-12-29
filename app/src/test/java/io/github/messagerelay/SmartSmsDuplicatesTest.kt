package io.github.messagerelay

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SmartSmsDuplicatesTest {
    private var time = 100_000L
    private val guard = SmartSmsDuplicates { time }
    private val number = "10690001"
    private val brand = "测试商户"
    private val original = "【测试商户】本次登录动态码为 123456，5 分钟内有效。"
    private val summary = "验证码 123456"

    private fun enqueue(sender: String = number, body: String = original) =
        guard.registerEnqueued(sender, body, time)

    private fun checkNotice(title: String = brand, body: String = summary): Boolean = runBlocking {
        guard.shouldSuppress(title, body, time) { time += it }
    }

    @Test fun alreadyQueuedOriginalSuppressesRewrittenNoticeImmediately() {
        enqueue()
        assertTrue(checkNotice())
        assertEquals(100_000L, time)
        assertTrue("同一毫秒到达" in guard.trace.render())
    }

    @Test fun originalCanArriveDuringWait() = runBlocking {
        val start = time
        assertTrue(guard.shouldSuppress(brand, summary, start) { remaining ->
            assertEquals(1_500L, remaining)
            time += 800
            enqueue()
            time = start + remaining
        })
        val report = DebugReport.render("test", 32, true, true, emptyList(), 0, guard.trace.render())
        assertTrue("通知先到 800 ms" in report)
        assertFalse(listOf(number, brand, "123456", original).any { it in report })
    }

    @Test fun noEnqueuedOriginalReleasesNotificationAtDeadline() {
        assertFalse(checkNotice())
        assertEquals(101_500L, time)
        assertTrue("1500 ms 后放行" in guard.trace.render())
    }

    @Test fun exactDeadlineIncludesOriginalButLateCommitDoesNot() = runBlocking {
        val start = time
        time += 1_500
        guard.registerEnqueued(number, original, start)
        assertTrue(guard.shouldSuppress(brand, summary, start) { error("deadline reached") })
        time += 1
        guard.registerEnqueued(number, original.replace("123456", "654321"), start)
        assertFalse(guard.shouldSuppress(brand, "验证码 654321", start) { error("deadline passed") })
    }

    @Test fun delayIsMeasuredFromNotificationReceipt() = runBlocking {
        val start = time
        time += 400
        assertFalse(guard.shouldSuppress(brand, summary, start) { remaining ->
            assertEquals(1_100L, remaining)
            time += remaining
        })
    }

    @Test fun windowUsesActualMillisecondsAcrossBuckets() {
        time += 9_999
        enqueue()
        time += 20_000
        assertTrue(checkNotice())
        assertTrue("广播先到 20000 ms" in guard.trace.render())
        time += 1
        assertFalse(checkNotice())
    }

    @Test fun samePhoneAndBodyWorksWithoutVerificationCode() {
        enqueue(body = "明日  开门")
        assertTrue(checkNotice(number, " 明日 开门 "))
    }

    @Test fun conflictingNumbersWinOverIdenticalMerchantAndBody() {
        enqueue()
        assertFalse(checkNotice("10690002", original))
    }

    @Test fun conflictingMerchantsWinOverMatchingNumberAndCode() {
        enqueue()
        assertFalse(checkNotice(number, "【另一商户】验证码 123456"))
        assertFalse(checkNotice("另一商户", summary))
    }

    @Test fun trailingMerchantAndBracketedCodeAreRecognized() {
        enqueue(body = "您的验证码：【123456】。请勿泄露。【测试商户】")
        assertTrue(checkNotice())
    }

    @Test fun unrelatedTitleOrGenericLabelCannotIdentifySender() {
        enqueue()
        assertFalse(checkNotice("信息"))
        enqueue(body = "【验证码】登录验证码 123456")
        assertFalse(checkNotice("验证码"))
    }

    @Test fun numericCandidatesOnEitherSideAreAmbiguous() {
        enqueue(body = "$original 参考号 7890")
        assertFalse(checkNotice())
        enqueue(body = original.replace("123456", "345678"))
        assertFalse(checkNotice(brand, "验证码 345678，尾号 4567"))
    }

    @Test fun anOrderIdAloneDoesNotEstablishVerificationCode() {
        enqueue(body = "【测试商户】订单 123456")
        assertFalse(checkNotice())
    }

    @Test fun maskedVerificationCodeDoesNotTurnOrderNumberIntoCode() {
        enqueue(body = "【测试商户】验证码已隐藏，订单 123456")
        assertFalse(checkNotice())
    }

    @Test fun multipleOriginalsAreNotCollapsedIntoOneCandidate() {
        enqueue()
        enqueue(sender = "10690002")
        assertFalse(checkNotice())
        assertTrue(checkNotice(number, original))
    }

    @Test fun identicalOriginalsOnTwoSimsAreAmbiguous() {
        enqueue()
        enqueue()
        assertFalse(checkNotice())
    }

    @Test fun differentCodesRemainIndependent() {
        enqueue()
        enqueue(body = original.replace("123456", "654321"))
        assertTrue(checkNotice())
        assertTrue(checkNotice(brand, "验证码 654321"))
        assertFalse(checkNotice(brand, "验证码 999999"))
    }

    @Test fun onlyExplicitOrDefaultSmsPackageUsesSmartMatching() {
        assertTrue(SmartSmsDuplicates.appliesTo("com.android.mms", null))
        assertTrue(SmartSmsDuplicates.appliesTo("com.android.mms", "com.android.mms"))
        assertTrue(SmartSmsDuplicates.appliesTo("example.default", "example.default"))
        assertFalse(SmartSmsDuplicates.appliesTo("example.messaging", "example.default"))
        assertFalse(SmartSmsDuplicates.appliesTo("example.messaging", null))
    }
}
