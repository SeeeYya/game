package mj.android

import kotlin.test.*
import mj.android.net.*
import mj.shared.PROTOCOL_VERSION
import mj.shared.ServerMsg

class NetworkDiagnosticsTest {
    private val welcome = ServerMsg.Welcome(Fixtures.players.first(), PROTOCOL_VERSION, 0, null)

    @Test fun emptyAndSingleSample() {
        assertEquals(PingSummary(0, null, null), summarizePings(emptyList()))
        assertEquals(PingSummary(1, 0.0, 0), summarizePings(listOf(0L)))
    }

    @Test fun medianAndNearestRankP95() {
        assertEquals(PingSummary(3, 12.0, 67), summarizePings(listOf(67L, 5L, 12L)))
        val descending = (20L downTo 1L).toList()
        assertEquals(PingSummary(20, 10.5, 19), summarizePings(descending))
        assertEquals(PingSummary(21, 11.0, 20), summarizePings(descending + 2000L))
        assertEquals(20L, descending.first())
    }

    @Test fun pongsAccumulateAcrossReconnects() {
        val state = Fixtures.state.reduce(ServerMsg.Pong(100, 0), 140)
            .reconnecting(190)
            .reduce(welcome, 390)
            .reduce(ServerMsg.Pong(410, 0), 445)
        assertEquals(listOf(40L, 35L), state.diagnostics.samples)
        assertEquals(35L, state.latency)
        assertEquals(listOf<Long?>(200), state.diagnostics.reconnects)
    }

    @Test fun countsOnlyOnlineDisconnectsAndTimesUntilWelcome() {
        val first = ClientState("http://localhost", Connection.CONNECTING)
            .reconnecting(100).reconnecting(200).reduce(welcome, 500)
        assertTrue(first.diagnostics.reconnects.isEmpty())
        val dropped = first.reconnecting(700).reconnecting(950)
        assertEquals(1, dropped.diagnostics.reconnects.size)
        assertEquals("重连中", dropped.diagnostics.reconnectLabel(0))
        val recovered = dropped.reduce(welcome, 1300).reduce(welcome, 1400)
            .reconnecting(2000).reduce(welcome, 2015)
        assertEquals(listOf<Long?>(600, 15), recovered.diagnostics.reconnects)
        assertNull(recovered.diagnostics.disconnectedAt)
    }

    @Test fun reportIncludesConnectionContextAndEachReconnect() {
        val stats = NetworkDiagnostics(network = "移动网络", samples = listOf(45, 32))
            .disconnected(100).connected(900).disconnected(1030)
        val title = "西南雀圣 · 网络诊断"
        val report = stats.report(title, "2026-12-18 20:15:00 +08:00", "0.1.24+0b22ff0", "https://mj.example.com")
        assertEquals(title, report.lineSequence().first())
        listOf("2026-12-18 20:15:00 +08:00", "0.1.24+0b22ff0", "https://mj.example.com", "移动网络",
            "Ping 样本  2", "中位数  38.5 ms", "P95  45 ms", "断线  2 次",
            "第 1 次重连  800 ms", "第 2 次重连  重连中").forEach { assertContains(report, it) }
    }
}
