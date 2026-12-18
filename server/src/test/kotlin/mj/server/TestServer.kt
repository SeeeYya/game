package mj.server

import io.ktor.client.HttpClient
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.call.body
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.withTimeout
import mj.rules.api.RoundFactory
import mj.shared.AuthResponse
import mj.shared.ClientMsg
import mj.shared.CreateInvitesRequest
import mj.shared.InvitesResponse
import mj.shared.MjJson
import mj.shared.RedeemRequest
import mj.shared.RoomView
import mj.shared.ServerMsg
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs

internal const val ADMIN = "test-admin"
internal typealias Socket = DefaultClientWebSocketSession

internal fun withDatabase(block: (Config) -> Unit) {
    val dir = File("build/tmp").apply { mkdirs() }
    val database = File.createTempFile("game", ".db", dir)
    try {
        block(Config(db = database.absolutePath, adminToken = ADMIN, bots = true, botDelayMs = 5))
    } finally {
        database.delete()
        File("$database-wal").delete()
        File("$database-shm").delete()
    }
}

internal fun serve(
    config: Config,
    factory: RoundFactory = FakeRounds,
    block: suspend TestServer.() -> Unit,
) = testApplication {
    application { gameServer(config, factory) }
    val http = createClient {
        install(WebSockets)
        install(ContentNegotiation) { json(MjJson) }
    }
    val server = TestServer(http)
    try {
        server.block()
    } finally {
        server.sockets.forEach { it.close() }
    }
}

internal class TestServer(val http: HttpClient) {
    val sockets = mutableListOf<Socket>()

    suspend inline fun <reified T> post(path: String, data: T, admin: String? = null): HttpResponse =
        http.post("/api/$path") {
            contentType(ContentType.Application.Json)
            if (admin != null) header("X-Admin-Token", admin)
            setBody(data)
        }

    suspend fun invite(): String =
        post("admin/invites", CreateInvitesRequest(), ADMIN).body<InvitesResponse>().codes.single()

    suspend fun account(name: String = "邻水") =
        post("redeem", RedeemRequest(invite(), name, 7)).body<AuthResponse>()

    suspend fun open(auth: AuthResponse, roomId: String? = null): Socket {
        val socket = http.webSocketSession("/ws?token=${auth.token}")
        sockets.add(socket)
        val welcome = assertIs<ServerMsg.Welcome>(socket.next())
        assertEquals(auth.player, welcome.player)
        assertEquals(roomId, welcome.roomId)
        assertIs<ServerMsg.Lobby>(socket.next())
        return socket
    }

    suspend fun player() = open(account())
}

internal suspend fun Socket.sendMsg(msg: ClientMsg) = send(MjJson.encodeToString<ClientMsg>(msg))

internal suspend fun Socket.next(): ServerMsg = withTimeout(10_000) {
    val frame = assertIs<Frame.Text>(incoming.receive())
    MjJson.decodeFromString<ServerMsg>(frame.readText())
}

internal suspend inline fun <reified T : ServerMsg> Socket.expect(): T {
    while (true) {
        val msg = next()
        if (msg is T) return msg
        check(msg !is ServerMsg.Error) { msg.toString() }
        check(msg !is ServerMsg.ActionResult || msg.ok) { msg.toString() }
    }
}

internal suspend fun Socket.room() = expect<ServerMsg.RoomUpdate>().room

internal suspend fun Socket.create(total: Int = 4): RoomView {
    sendMsg(ClientMsg.CreateRoom(total))
    return room()
}

internal suspend fun Socket.addBots(n: Int) {
    repeat(n) {
        sendMsg(ClientMsg.AddBot())
        room()
    }
}
