package io.github.messagerelay

internal enum class SmsReason(val label: String, val suppress: Boolean = false) {
    SAME_BODY("来源和正文一致", true),
    SAME_CODE("来源和唯一验证码一致", true),
    PHONE_CONFLICT("号码冲突"),
    MERCHANT_CONFLICT("商家冲突"),
    AMBIGUOUS_FIELDS("存在多个商家或数字候选"),
    SOURCE_UNKNOWN("无法确认同一来源"),
    CONTENT_MISMATCH("正文或唯一验证码不匹配"),
    MULTIPLE_MATCHES("多条原文同时匹配"),
    NO_MATCH_AMONG_SEVERAL("多条候选原文均不匹配"),
    NO_QUEUE("截止时，20 秒窗口内没有可用的已入队原文"),
    LATE_QUEUE("候选原文在等待截止后才入队")
}

// The diagnostic buffer accepts only monotonic times and predefined reasons.
internal class SmsDecisionTrace {
    private data class Event(val received: Long, val waited: Long = 0, val reason: SmsReason? = null, val matchedAt: Long? = null)
    private val events = ArrayDeque<Event>()

    fun broadcast(received: Long) = add(Event(received))

    fun notification(received: Long, decided: Long, reason: SmsReason, matchedAt: Long?) =
        add(Event(received, (decided - received).coerceAtLeast(0), reason, matchedAt))

    @Synchronized private fun add(event: Event) {
        if (events.size == 40) events.removeFirst()
        events.addLast(event)
    }

    @Synchronized fun render(): String = buildString {
        appendLine("短信去重诊断（本次进程，最近 40 个事件）")
        if (events.isEmpty()) {
            append("暂无诊断事件")
            return@buildString
        }
        appendLine("按到达时间排列；相邻事件不一定属于同一条短信。")
        val ordered = events.sortedBy { it.received }
        val start = ordered.first().received
        for (event in ordered) {
            append("+${event.received - start} ms · ")
            val reason = event.reason
            if (reason == null) {
                appendLine("广播到达")
                continue
            }
            append("通知到达 · ${event.waited} ms 后")
            append(if (reason.suppress) "去重" else "放行")
            append(" · ${reason.label}")
            event.matchedAt?.let { broadcast ->
                val delta = event.received - broadcast
                append(when {
                    delta > 0 -> " · 广播先到 $delta ms"
                    delta < 0 -> " · 通知先到 ${-delta} ms"
                    else -> " · 同一毫秒到达"
                })
            }
            appendLine()
        }
    }.trimEnd()
}
