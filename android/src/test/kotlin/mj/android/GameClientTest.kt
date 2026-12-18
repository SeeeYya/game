package mj.android

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.*
import mj.android.net.GameClient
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GameClientTest {
    private val room = Fixtures.playing(Fixtures.actions)
    private val auth = AuthResponse(Fixtures.players.first(), "test-token")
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

    private fun await(description: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition()) {
            shadowOf(Looper.getMainLooper()).idle()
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
                val redeem = server.takeRequest()
                assertEquals("/api/redeem", redeem.path)
                assertEquals(request, MjJson.decodeFromString<RedeemRequest>(redeem.body.readUtf8()))
                client.play(1, Fixtures.actions.decisionId, Action.Hu)
                await("ActionResult after reconnect") { plays.size >= 2 && client.state.value.pending == null }
                repeat(2) { assertEquals("/ws?token=test-token", server.takeRequest().path) }
                assertEquals(plays.first(), plays.last())
                assertEquals(4, UUID.fromString(plays.first().actionId).version())
                assertEquals(2, plays.size)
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
