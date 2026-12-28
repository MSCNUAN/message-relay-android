package io.github.messagerelay

import org.junit.Assert.*
import org.junit.Test

class DebugReportTest {
    private fun render(rows: List<DebugRecord>) = DebugReport.render("0.1.4", 32, false, true, rows, 6_000_000)

    @Test fun onlyAllowlistedFieldsLeaveTheReport() {
        val secret = "private-10690001-123456-https://example.test/key"
        val rows = listOf(
            DebugRecord(0, "部分成功", """[{"channel":"$secret","type":"bark","httpStatus":401,"error":"$secret"}]"""),
            DebugRecord(0, secret, """[{"type":"$secret","httpStatus":"$secret"}]"""),
            DebugRecord(0, "已过滤", "malformed $secret"))
        val report = render(rows)
        assertFalse(report.contains(secret))
        assertTrue(report.contains("部分成功 · Bark · HTTP 401"))
        assertTrue(report.contains("未知 · 未知渠道"))
        assertTrue(report.contains("已过滤 · 未知渠道"))
    }

    @Test fun handlesEmptyShortAndFullHistory() {
        for (count in listOf(0, 1, 20, 21)) {
            val report = render(List(count) { DebugRecord(6_000_000L - it * 60_000, "成功", "[]") })
            assertEquals(minOf(count, 20), report.lines().count { "分钟前" in it })
            assertEquals(count == 0, "暂无转发记录" in report)
            assertFalse("20 分钟前" in report)
        }
    }
}
