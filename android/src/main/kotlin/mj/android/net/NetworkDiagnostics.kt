package mj.android.net

data class PingSummary(val count: Int, val medianMs: Double?, val p95Ms: Long?) {
    val medianLabel: String get() = medianMs?.toString()?.removeSuffix(".0")?.plus(" ms") ?: "暂无"
    val p95Label: String get() = p95Ms?.let { "$it ms" } ?: "暂无"
}

/** 中位数取中间两个观测值的均值，P95 取从小到大第 ceil(0.95 * n) 个。 */
fun summarizePings(samples: List<Long>): PingSummary {
    if (samples.isEmpty()) return PingSummary(0, null, null)
    val sorted = samples.sorted()
    val n = sorted.size
    val median = (sorted[(n - 1) / 2].toDouble() + sorted[n / 2]) / 2
    return PingSummary(n, median, sorted[sorted.lastIndex - n / 20])
}

data class NetworkDiagnostics(
    val network: String = "未知",
    val samples: List<Long> = emptyList(),
    /** 每次从在线状态断开占一项，尚未重连成功时耗时为空。 */
    val reconnects: List<Long?> = emptyList(),
    val disconnectedAt: Long? = null,
) {
    fun disconnected(now: Long): NetworkDiagnostics =
        if (disconnectedAt != null) this else copy(reconnects = reconnects + null, disconnectedAt = now)

    fun connected(now: Long): NetworkDiagnostics {
        val start = disconnectedAt ?: return this
        return copy(reconnects = reconnects.dropLast(1) + (now - start).coerceAtLeast(0), disconnectedAt = null)
    }

    fun reconnectLabel(index: Int): String = when {
        reconnects[index] != null -> "${reconnects[index]} ms"
        index == reconnects.lastIndex && disconnectedAt != null -> "重连中"
        else -> "已中止"
    }

    fun report(title: String, time: String, version: String, server: String): String = buildString {
        val pings = summarizePings(samples)
        appendLine(title)
        appendLine("时间  $time")
        appendLine("版本  $version")
        appendLine("服务器  $server")
        appendLine("网络  $network")
        appendLine("Ping 样本  ${pings.count}")
        appendLine("中位数  ${pings.medianLabel}")
        appendLine("P95  ${pings.p95Label}")
        append("断线  ${reconnects.size} 次")
        reconnects.indices.forEach { append("\n第 ${it + 1} 次重连  ${reconnectLabel(it)}") }
    }
}
