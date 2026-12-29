package io.github.messagerelay

import org.json.JSONArray

data class DebugRecord(val createdAt: Long, val status: String, val channelResults: String)

internal object DebugReport {
    private val statuses = setOf("成功", "部分成功", "发送失败", "已过滤", "未配置渠道")
    private val channels = mapOf("bark" to "Bark", "feishu" to "飞书", "dingtalk" to "钉钉")
    const val LIMIT = 20

    fun render(version: String, api: Int, listener: Boolean, sms: Boolean, rows: List<DebugRecord>, now: Long, smsTrace: String = "") = buildString {
        appendLine("消息接力诊断报告")
        appendLine("应用版本 $version · Android API $api")
        appendLine("通知读取：" + if (listener) "已开启" else "未开启")
        appendLine("短信接收权限：" + if (sms) "已授予" else "未授予")
        appendLine()
        appendLine("最近转发结果（${minOf(rows.size, LIMIT)} 条）")
        if (rows.isEmpty()) appendLine("暂无转发记录")
        rows.take(LIMIT).forEach { row ->
            val minutes = (now - row.createdAt.coerceIn(0, now)) / 60_000
            val status = row.status.takeIf(statuses::contains) ?: "未知"
            val results = runCatching { JSONArray(row.channelResults) }.getOrNull()
            val details = buildList {
                for (i in 0 until (results?.length() ?: 0)) {
                    val item = results?.optJSONObject(i) ?: continue
                    val type = channels[item.optString("type").lowercase()] ?: "未知渠道"
                    val code = (item.opt("httpStatus") as? Int)?.takeIf { it in 100..599 }
                    add(if (code == null) type else "$type · HTTP $code")
                }
            }
            appendLine("${minutes} 分钟前 · $status · ${details.distinct().joinToString("、").ifEmpty { "未知渠道" }}")
        }
        if (smsTrace.isNotEmpty()) {
            appendLine()
            append(smsTrace)
        }
    }.trimEnd()
}
