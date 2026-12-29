package io.github.messagerelay

import java.security.MessageDigest
import kotlinx.coroutines.delay

/** Times are local elapsed milliseconds, never SMS timestamps supplied by a sender. */
internal class SmartSmsDuplicates(private val now: () -> Long) {
    private data class Entry(val content: SmsEvidence, val receivedAt: Long, val enqueuedAt: Long)
    private val entries = mutableListOf<Entry>()
    val trace = SmsDecisionTrace()

    @Synchronized
    fun registerEnqueued(sender: String, body: String, receivedAt: Long) {
        val enqueuedAt = now()
        prune(enqueuedAt)
        entries.add(Entry(SmsEvidence.from(sender, body), receivedAt, enqueuedAt))
    }

    suspend fun shouldSuppress(
        title: String,
        body: String,
        receivedAt: Long,
        wait: suspend (Long) -> Unit = { delay(it) }
    ): Boolean {
        val notification = SmsEvidence.from(title, body)
        val deadline = receivedAt + WAIT_MS
        val early = decide(notification, receivedAt, deadline, final = false)
        if (early) return true
        val remaining = deadline - now()
        if (remaining > 0) wait(remaining)
        return decide(notification, receivedAt, deadline, final = true)
    }

    @Synchronized
    private fun decide(notification: SmsEvidence, receivedAt: Long, deadline: Long, final: Boolean): Boolean {
        val decidedAt = now()
        prune(decidedAt)
        val nearby = entries.filter { it.receivedAt in (receivedAt - WINDOW_MS)..(receivedAt + WINDOW_MS) }
        val eligible = nearby.filter { it.enqueuedAt <= deadline }
        val comparisons = eligible.map { it to it.content.compare(notification) }
        val matches = comparisons.filter { it.second.suppress }
        val matched = matches.singleOrNull()
        if (matched == null && !final) return false
        val reason = when {
            matched != null -> matched.second
            matches.size > 1 -> SmsReason.MULTIPLE_MATCHES
            eligible.isEmpty() && nearby.isNotEmpty() -> SmsReason.LATE_QUEUE
            eligible.isEmpty() -> SmsReason.NO_QUEUE
            comparisons.size == 1 -> comparisons.first().second
            else -> SmsReason.NO_MATCH_AMONG_SEVERAL
        }
        trace.notification(receivedAt, decidedAt, reason, matched?.first?.receivedAt)
        return reason.suppress
    }

    private fun prune(time: Long) {
        entries.removeAll { time - it.receivedAt > WINDOW_MS + WAIT_MS }
    }

    companion object {
        private const val WAIT_MS = 1_500L
        private const val WINDOW_MS = 20_000L

        fun appliesTo(packageName: String, defaultSmsPackage: String?): Boolean =
            packageName == "com.android.mms" || packageName == defaultSmsPackage
    }
}

// Cache only digests of the comparison fields, never the original number, code or SMS text.
private data class SmsEvidence(
    val phone: String?,
    val merchant: String?,
    val body: String?,
    val code: String?,
    val ambiguous: Boolean
) {
    fun compare(other: SmsEvidence): SmsReason {
        if (ambiguous || other.ambiguous) return SmsReason.AMBIGUOUS_FIELDS
        if (phone != null && other.phone != null && phone != other.phone) return SmsReason.PHONE_CONFLICT
        if (merchant != null && other.merchant != null && merchant != other.merchant) return SmsReason.MERCHANT_CONFLICT
        val sameSource = (phone != null && phone == other.phone) || (merchant != null && merchant == other.merchant)
        return when {
            !sameSource -> SmsReason.SOURCE_UNKNOWN
            body != null && body == other.body -> SmsReason.SAME_BODY
            code != null && code == other.code -> SmsReason.SAME_CODE
            else -> SmsReason.CONTENT_MISMATCH
        }
    }

    companion object {
        private val whitespace = Regex("""\s+""")
        private val phone = Regex("""\+?[0-9][0-9 ()-]*""")
        private val signature = Regex("""【([^【】\r\n]{1,40})】|\[([^\[\]\r\n]{1,40})\]""")
        private val digits = Regex("""[0-9]+""")
        private const val OTP_LABEL = """(?:验证码|校验码|动态码|动态密码|验证代码|\b(?:otp|verification code|security code)\b)"""
        private val labeledCode = Regex(
            """$OTP_LABEL\s*(?:为|是|is)?[\s:：、【\[(（-]*([0-9]{4,8})(?![0-9])|(?<![0-9])([0-9]{4,8})\s*(?:是您的|是你的|is your)\s*$OTP_LABEL""",
            RegexOption.IGNORE_CASE
        )
        private val genericTitles = setOf("信息", "短信", "新短信", "验证码", "动态码", "校验码", "通知", "messages", "messaging", "sms", "otp")

        fun from(source: String, text: String): SmsEvidence {
            val title = source.trim()
            val number = title.takeIf(phone::matches)?.filter { it.isDigit() || it == '+' }
            val normalized = text.trim().replace(whitespace, " ")
            val brands = signature.findAll(normalized)
                .filter { it.range.first == 0 || it.range.last == normalized.lastIndex }
                .map { it.groupValues[1].ifEmpty { it.groupValues[2] }.trim() }
                .filter { it.any(Char::isLetter) }.toMutableSet()
            if (number == null && title.isNotBlank()) {
                val bracketed = signature.matchEntire(title)
                brands.add(bracketed?.let { it.groupValues[1].ifEmpty { it.groupValues[2] }.trim() } ?: title)
            }
            brands.removeAll { it.lowercase() in genericTitles }
            val candidates = digits.findAll(normalized).map { it.value }.filter { it.length in 4..8 }.toSet()
            val labeled = labeledCode.find(normalized)
            val code = candidates.singleOrNull()?.takeIf {
                normalized == it || (labeled != null && it in labeled.groupValues.drop(1))
            }
            return SmsEvidence(digest(number), digest(brands.singleOrNull()), digest(normalized),
                digest(code), brands.size > 1 || candidates.size > 1)
        }

        private fun digest(value: String?): String? {
            if (value.isNullOrBlank()) return null
            val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            return java.util.Base64.getEncoder().encodeToString(bytes)
        }
    }
}
