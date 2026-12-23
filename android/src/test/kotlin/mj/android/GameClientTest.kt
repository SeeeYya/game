package mj.android

import android.os.Looper
import java.time.Duration
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.*
import mj.android.data.Prefs
import mj.android.data.Voice
import mj.android.net.Connection
import mj.android.net.GameClient
import mj.android.net.PENDING_TIMEOUT_MILLIS
import mj.android.net.PENDING_TIMEOUT_NOTICE
import mj.android.net.PROBE_TIMEOUT_MILLIS
import mj.rules.api.Action
import mj.shared.*
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GameClientTest {
    private val room = Fixtures.playing(Fixtures.actions)
    private val auth = AuthResponse(Fixtures.players.first(), "test-token")
    private val welcome = ServerMsg.Welcome(auth.player, PROTOCOL_VERSION, 0, room.roomId)
    private val plays = CopyOnWriteArrayList<ClientMsg.Play>()

    private fun connection(initialRoom: RoomView? = room) = MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            fun send(msg: ServerMsg) = webSocket.send(MjJson.encodeToString(ServerMsg.serializer(), msg))
            send(ServerMsg.Welcome(auth.player, PROTOCOL_VERSION, 0, initialRoom?.roomId))
            send(ServerMsg.Lobby(Fixtures.lobby))
            initialRoom?.let { send(ServerMsg.RoomUpdate(it)) }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            when (val msg = MjJson.decodeFromString<ClientMsg>(text)) {
                is ClientMsg.Ping -> webSocket.send(MjJson.encodeToString(ServerMsg.serializer(),
                    ServerMsg.Pong(msg.clientTime, 0)))
                is ClientMsg.Play -> {
                    plays.add(msg)
                    if (plays.size == 1) webSocket.close(1000, "disconnect before acknowledgement")
                    else webSocket.send(MjJson.encodeToString(ServerMsg.serializer(), ServerMsg.ActionResult(msg.actionId, true)))
                }
                else -> Unit
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, "")
        }
    })

    /** 不回应 Play 的连接。pong 为真时模拟服务端出错后不回 ActionResult，为假时模拟已经失效的连接。 */
    private fun silent(vararg messages: ServerMsg, pong: Boolean) = MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            messages.forEach { webSocket.send(MjJson.encodeToString(ServerMsg.serializer(), it)) }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val msg = MjJson.decodeFromString<ClientMsg>(text)
            if (msg is ClientMsg.Play) plays.add(msg)
            if (msg is ClientMsg.Ping && pong) webSocket.send(MjJson.encodeToString(ServerMsg.serializer(),
                ServerMsg.Pong(msg.clientTime, 0)))
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, "")
        }
    })

    /** 每次 Welcome 之后都发来无法解析的消息，如旧安装包遇到新版服务端。 */
    private fun unreadable() = MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(MjJson.encodeToString(ServerMsg.serializer(), welcome))
            webSocket.send("""{"type":"future"}""")
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, "")
        }
    })

    /** 服务端拒绝凭据：先发 Error(INVALID_TOKEN) 再关闭，可选择在 Welcome 之后才发。 */
    private fun rejected(afterWelcome: Boolean) = MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            fun send(msg: ServerMsg) = webSocket.send(MjJson.encodeToString(ServerMsg.serializer(), msg))
            if (afterWelcome) send(ServerMsg.Welcome(auth.player, PROTOCOL_VERSION, 0, null))
            send(ServerMsg.Error(ApiError(ErrorCode.INVALID_TOKEN, "invalid token")))
            webSocket.close(4401, "invalid token")
        }
    })

    private val invalidToken = MockResponse().setResponseCode(401)
        .setBody(MjJson.encodeToString(ApiError(ErrorCode.INVALID_TOKEN, "expired")))

    /** step 大于 0 时每轮推进主线程时钟，用于等待退避重连和超时。 */
    private fun await(description: String, step: Duration = Duration.ZERO, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition()) {
            shadowOf(Looper.getMainLooper()).idleFor(step)
            check(System.nanoTime() < deadline) { "Timed out waiting for $description" }
            Thread.sleep(10)
        }
    }

    private fun withLobby(test: (MockWebServer, GameClient) -> Unit) {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(MjJson.encodeToString(AuthResponse.serializer(), auth)))
            server.enqueue(connection(initialRoom = null))
            server.start()
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { activity ->
                val client = ViewModelProvider(activity.get())[GameClient::class.java]
                client.login(server.url("/").toString(), RedeemRequest("ABCDEFGH", "小川", 0))
                await("lobby") { client.state.value.lobby == Fixtures.lobby }
                assertEquals("/api/redeem", server.takeRequest().path)
                assertEquals("/ws?token=test-token", server.takeRequest().path)
                test(server, client)
            }
        }
    }

    private fun MockWebServer.assertGet(path: String) {
        val request = assertNotNull(takeRequest(2, TimeUnit.SECONDS))
        assertEquals("GET", request.method)
        assertEquals(path, request.path)
        assertEquals("Bearer ${auth.token}", request.getHeader("Authorization"))
    }

    @Test fun retiredServerMovesToDirectAddressAndKeepsAuth() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { activity ->
            val prefs = Prefs(activity.get())
            prefs.save("https://mj.caixukun.cv", auth)
            assertEquals("https://8.134.134.53:18443", prefs.server)
            assertEquals(auth, prefs.auth)
            prefs.save("https://mj.example.com", auth)
            assertEquals("https://mj.example.com", prefs.server)
        }
    }

    @Test fun soundDefaultsOnAndSurvivesLogoutAndRestart() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { activity ->
            val client = ViewModelProvider(activity.get())[GameClient::class.java]
            assertTrue(client.state.value.soundEnabled)
            client.setSoundEnabled(false)
            assertFalse(client.state.value.soundEnabled)
            client.logout()
            assertFalse(client.state.value.soundEnabled)
        }
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { activity ->
            val client = ViewModelProvider(activity.get())[GameClient::class.java]
            assertFalse(client.state.value.soundEnabled)
            client.setSoundEnabled(true)
            assertTrue(Prefs(activity.get()).soundEnabled)
        }
    }

    @Test fun musicDefaultsOnAndSurvivesLogoutAndRestart() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { activity ->
            val client = ViewModelProvider(activity.get())[GameClient::class.java]
            assertTrue(client.state.value.musicEnabled)
            client.setMusicEnabled(false)
            client.logout()
            assertFalse(client.state.value.musicEnabled)
            assertTrue(client.state.value.soundEnabled)
        }
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { activity ->
            val client = ViewModelProvider(activity.get())[GameClient::class.java]
            assertFalse(client.state.value.musicEnabled)
            client.setMusicEnabled(true)
            assertTrue(Prefs(activity.get()).musicEnabled)
        }
    }

    @Test fun voiceAndVibrationSurviveLogoutAndRestart() {
        fun checkSettings(client: GameClient) {
            assertFalse(client.state.value.voiceEnabled)
            assertEquals(Voice.MALE, client.state.value.voice)
            assertFalse(client.state.value.vibrationEnabled)
            assertTrue(client.state.value.soundEnabled)
        }
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { activity ->
            val client = ViewModelProvider(activity.get())[GameClient::class.java]
            assertTrue(client.state.value.voiceEnabled)
            assertEquals(Voice.FEMALE, client.state.value.voice)
            assertTrue(client.state.value.vibrationEnabled)
            client.setVoice(Voice.MALE)
            client.setVoiceEnabled(false)
            client.setVibrationEnabled(false)
            checkSettings(client)
            client.logout()
            checkSettings(client)
        }
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { activity ->
            val client = ViewModelProvider(activity.get())[GameClient::class.java]
            checkSettings(client)
            client.setVoiceEnabled(true)
            assertEquals(Voice.MALE, client.state.value.voice)
            client.setVoice(Voice.FEMALE)
            client.setVibrationEnabled(true)
            val prefs = Prefs(activity.get())
            assertTrue(prefs.voiceEnabled)
            assertEquals(Voice.FEMALE, prefs.voice)
            assertTrue(prefs.vibrationEnabled)
        }
    }

    @Test fun loadsMatchesAndDetailsAndReturnsToTheSameList() = withLobby { server, client ->
        server.enqueue(MockResponse().setBody(MjJson.encodeToString(Fixtures.matches)))
        server.enqueue(MockResponse().setBody(MjJson.encodeToString(Fixtures.detail)))
        client.showHistory(null)
        await("match list") { client.state.value.history?.matches != null }
        server.assertGet("/api/matches")
        assertEquals(Fixtures.matches, client.state.value.history?.matches)

        client.showHistory(Fixtures.completed.roomId)
        await("match detail") { client.state.value.history?.detail != null }
        server.assertGet("/api/matches/638521")
        assertEquals(Fixtures.detail, client.state.value.history?.detail)
        assertNull(client.state.value.roomId)

        client.backFromHistory()
        assertNull(client.state.value.history?.roomId)
        assertNull(client.state.value.history?.detail)
        assertEquals(Fixtures.matches, client.state.value.history?.matches)
        client.backFromHistory()
        assertNull(client.state.value.history)
    }

    @Test fun retriesFailedHistoryRequestAndHandlesInvalidToken() = withLobby { server, client ->
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setBody("[]"))
        server.enqueue(MockResponse().setResponseCode(401)
            .setBody(MjJson.encodeToString(ApiError(ErrorCode.INVALID_TOKEN, "expired"))))
        client.showHistory(null)
        await("error") { client.state.value.history?.error != null }
        client.showHistory(null)
        await("empty list") { client.state.value.history?.matches == emptyList<MatchSummary>() }
        assertNull(client.state.value.history?.error)
        client.backFromHistory()
        client.showHistory(null)
        await("sign-out") { client.state.value.player == null }
        assertNull(client.state.value.history)
        assertContains(client.state.value.notice!!, "失效")
    }

    @Test fun missingMatchAndCancelledDetailKeepTheList() = withLobby { server, client ->
        server.enqueue(MockResponse().setBody(MjJson.encodeToString(Fixtures.matches)))
        server.enqueue(MockResponse().setResponseCode(404)
            .setBody(MjJson.encodeToString(ApiError(ErrorCode.ROOM_NOT_FOUND, "找不到该场战绩"))))
        server.enqueue(MockResponse().setBody(MjJson.encodeToString(Fixtures.detail)))
        client.showHistory(null)
        await("match list") { client.state.value.history?.matches != null }
        client.showHistory(Fixtures.completed.roomId)
        await("not found") { client.state.value.history?.error != null }
        assertEquals("找不到该场战绩", client.state.value.history?.error)
        client.showHistory(Fixtures.completed.roomId)
        client.backFromHistory()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(client.state.value.history?.roomId)
        assertEquals(Fixtures.matches, client.state.value.history?.matches)
    }

    private fun signIn(vararg responses: MockResponse, test: (MockWebServer, GameClient) -> Unit) {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(MjJson.encodeToString(AuthResponse.serializer(), auth)))
            responses.forEach(server::enqueue)
            server.start()
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { activity ->
                val client = ViewModelProvider(activity.get())[GameClient::class.java]
                client.login(server.url("/").toString(), RedeemRequest("ABCDEFGH", "小川", 0))
                assertEquals("/api/redeem", server.takeRequest().path)
                test(server, client)
            }
        }
    }

    private fun assertSignedOut(server: MockWebServer, client: GameClient, requests: Int) {
        // 登录过程中 player 也为空，因此以失效提示为准。
        await("sign-out", Duration.ofMillis(100)) { client.state.value.notice != null }
        assertNull(client.state.value.player)
        assertContains(client.state.value.notice!!, "失效")
        assertFalse(client.state.value.canRestore)
        assertEquals(Connection.OFFLINE, client.state.value.connection)
        // 不再重连：继续推进时钟也没有新的请求。
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30))
        Thread.sleep(200)
        assertEquals(requests, server.requestCount)
    }

    @Test fun pendingPlayIsReleasedWhenNoActionResultArrives() = signIn(
        silent(welcome, ServerMsg.RoomUpdate(room), pong = true),
    ) { _, client ->
        await("room") { client.state.value.room == room }
        client.play(1, Fixtures.actions.decisionId, Action.Peng)
        await("play delivered and probe answered") { plays.size == 1 && client.state.value.diagnostics.samples.size == 2 }
        assertNotNull(client.state.value.pending)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(PENDING_TIMEOUT_MILLIS - 100))
        assertNotNull(client.state.value.pending)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertNull(client.state.value.pending)
        assertEquals(PENDING_TIMEOUT_NOTICE, client.state.value.notice)
        assertEquals(Connection.ONLINE, client.state.value.connection)
    }

    /** 连接已失效时出牌：5 秒内发现并重连，用原编号重发，不需要玩家再点一次。 */
    @Test fun playOnDeadConnectionReconnectsAndResends() = signIn(
        silent(welcome, ServerMsg.RoomUpdate(room), pong = false), connection(),
    ) { server, client ->
        await("room") { client.state.value.room == room }
        client.play(1, Fixtures.actions.decisionId, Action.Peng)
        await("play delivered") { plays.size == 1 }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(PROBE_TIMEOUT_MILLIS - 100))
        assertEquals(Connection.ONLINE, client.state.value.connection)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        await("ActionResult after reconnect") { plays.size == 2 && client.state.value.pending == null }
        assertEquals(plays.first(), plays.last())
        assertNull(client.state.value.notice)
        assertEquals(3, server.requestCount)
    }

    @Test fun returningToHealthyConnectionKeepsIt() = signIn(connection()) { server, client ->
        await("room and pong") { client.state.value.room == room && client.state.value.latency != null }
        client.checkConnection()
        await("probe answered") { client.state.value.diagnostics.samples.size == 2 }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(PROBE_TIMEOUT_MILLIS))
        assertEquals(Connection.ONLINE, client.state.value.connection)
        assertEquals(2, server.requestCount)
    }

    /** 锁屏几分钟后服务端必然已断开，回来时不必再等探测超时。 */
    @Test fun returningAfterLongSleepReconnectsAtOnce() = signIn(connection(), connection()) { server, client ->
        await("room and pong") { client.state.value.room == room && client.state.value.latency != null }
        ShadowSystemClock.simulateDeepSleep(Duration.ofMinutes(5))
        client.checkConnection()
        await("reconnect") { client.state.value.connectionId == 2L && client.state.value.connection == Connection.ONLINE }
        assertEquals(3, server.requestCount)
    }

    @Test fun returningDuringBackoffRetriesAtOnce() = signIn(
        MockResponse().setResponseCode(503), connection(),
    ) { _, client ->
        await("failed handshake") { client.state.value.connection == Connection.RECONNECTING }
        client.checkConnection()
        await("room without waiting") { client.state.value.room == room }
    }

    @Test fun connectionsLostRightAfterWelcomeBackOff() = signIn(*Array(4) { unreadable() }) { server, client ->
        fun assertRequests(expected: Int) {
            await("$expected requests") { server.requestCount == expected }
            repeat(20) {
                Thread.sleep(10)
                shadowOf(Looper.getMainLooper()).idle()
            }
            assertEquals(expected, server.requestCount)
        }
        // 登录、首次连接和断开后的立即重连，之后依次等待 1 秒和 2 秒。
        assertRequests(3)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertRequests(4)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertRequests(4)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertRequests(5)
        assertNotNull(client.state.value.player)
    }

    @Test fun invalidTokenBeforeWelcomeReturnsToLogin() = signIn(rejected(afterWelcome = false)) { server, client ->
        assertSignedOut(server, client, requests = 2)
    }

    @Test fun invalidTokenAfterWelcomeReturnsToLogin() = signIn(rejected(afterWelcome = true)) { server, client ->
        assertSignedOut(server, client, requests = 2)
    }

    @Test fun threeFailedHandshakesCheckTheSessionAndSignOutOn401() = signIn(
        *Array(3) { MockResponse().setResponseCode(503) }, invalidToken,
    ) { server, client ->
        assertSignedOut(server, client, requests = 5)
        assertEquals(List(3) { "/ws?token=test-token" } + "/api/session", List(4) { server.takeRequest().path })
    }

    @Test fun validSessionAfterFailedHandshakesKeepsReconnecting() = signIn(
        *Array(3) { MockResponse().setResponseCode(503) },
        MockResponse().setBody(MjJson.encodeToString(AuthResponse.serializer(), auth)),
        connection(),
    ) { server, client ->
        await("room after retries", Duration.ofMillis(100)) { client.state.value.room == room }
        assertNotNull(client.state.value.player)
        assertTrue(client.state.value.diagnostics.reconnects.isEmpty())
        assertEquals(List(3) { "/ws?token=test-token" } + "/api/session" + "/ws?token=test-token",
            List(5) { server.takeRequest().path })
    }

    @Test fun logoutDuringReconnectPreservesSamplesAndEndsTiming() = signIn(
        connection(), MockResponse().setResponseCode(503),
    ) { _, client ->
        await("room and pong") { client.state.value.room == room && client.state.value.latency != null }
        val samples = client.state.value.diagnostics.samples
        client.play(1, Fixtures.actions.decisionId, Action.Hu)
        await("disconnect") { client.state.value.connection == Connection.RECONNECTING }
        client.logout()
        val stats = client.state.value.diagnostics
        assertEquals(samples, stats.samples)
        assertNull(stats.disconnectedAt)
        assertEquals("已中止", stats.reconnectLabel(0))
    }

    @Test fun redeemRejoinResendAndRestore() {
        MockWebServer().use { server ->
            val response = MjJson.encodeToString(AuthResponse.serializer(), auth)
            server.enqueue(MockResponse().setBody(response))
            server.enqueue(connection())
            server.enqueue(connection())
            server.enqueue(MockResponse().setBody(response))
            server.enqueue(connection())
            server.start()
            val address = server.url("/").toString()
            val request = RedeemRequest("ABCDEFGH", auth.player.nickname, auth.player.avatar)
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { activity ->
                val client = ViewModelProvider(activity.get())[GameClient::class.java]
                client.login(address, request)
                await("Welcome, room and pong") { client.state.value.room == room && client.state.value.latency != null }
                assertEquals(client.state.value.latency, client.state.value.diagnostics.samples.single())
                val redeem = server.takeRequest()
                assertEquals("/api/redeem", redeem.path)
                assertEquals(request, MjJson.decodeFromString<RedeemRequest>(redeem.body.readUtf8()))
                client.play(1, Fixtures.actions.decisionId, Action.Hu)
                await("ActionResult after reconnect") { plays.size >= 2 && client.state.value.pending == null }
                repeat(2) { assertEquals("/ws?token=test-token", server.takeRequest().path) }
                assertEquals(plays.first(), plays.last())
                assertEquals(4, UUID.fromString(plays.first().actionId).version())
                assertEquals(2, plays.size)
                assertNotNull(client.state.value.diagnostics.reconnects.single())
            }
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { activity ->
                val client = ViewModelProvider(activity.get())[GameClient::class.java]
                await("automatic sign-in") { client.state.value.room == room }
                val restore = server.takeRequest()
                assertEquals("/api/session", restore.path)
                assertEquals(SessionRequest(auth.token), MjJson.decodeFromString<SessionRequest>(restore.body.readUtf8()))
                client.logout()
                assertNull(client.state.value.player)
            }
        }
    }
}
