package mj.server

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp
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
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.runBlocking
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
    val http = createClient { protocol() }
    TestServer(http).run(block)
}

/** 真实的 Netty 端口加安装包所用的 OkHttp 引擎，用于验证压缩等只在网络上生效的行为。 */
internal fun serveNetty(config: Config, factory: RoundFactory, block: suspend TestServer.() -> Unit) = runBlocking {
    val engine = embeddedServer(Netty, port = 0, host = "127.0.0.1") { gameServer(config, factory) }.start()
    try {
        val port = engine.engine.resolvedConnectors().single().port
        HttpClient(OkHttp) { protocol() }.use { TestServer(it, "127.0.0.1:$port").run(block) }
    } finally {
        engine.stop(0, 5_000)
    }
}

private fun HttpClientConfig<*>.protocol() {
    install(WebSockets)
    install(ContentNegotiation) { json(MjJson) }
}

internal class TestServer(val http: HttpClient, val host: String = "localhost") {
    val sockets = mutableListOf<Socket>()

    suspend fun run(block: suspend TestServer.() -> Unit) = try {
        block()
    } finally {
        sockets.forEach { it.close() }
    }

    suspend inline fun <reified T> post(path: String, data: T, admin: String? = null): HttpResponse =
        http.post("http://$host/api/$path") {
            contentType(ContentType.Application.Json)
            if (admin != null) header("X-Admin-Token", admin)
            setBody(data)
        }

    suspend fun invite(): String =
        post("admin/invites", CreateInvitesRequest(), ADMIN).body<InvitesResponse>().codes.single()

    suspend fun account(name: String = "邻水") =
        post("redeem", RedeemRequest(invite(), name, 7)).body<AuthResponse>()

    suspend fun open(auth: AuthResponse, roomId: String? = null): Socket {
        val socket = http.webSocketSession("ws://$host/ws?token=${auth.token}")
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
