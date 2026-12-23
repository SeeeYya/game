package mj.server

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationStopPreparing
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.ApplicationStopping
import io.ktor.server.application.install
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.extensionOrNull
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mj.rules.api.RoundFactory
import mj.rules.game.LinshuiRounds
import mj.rules.scoring.LinshuiScoring
import mj.server.auth.Accounts
import mj.server.auth.RequestError
import mj.server.db.Database
import mj.server.db.RoomStore
import mj.server.room.RoomManager
import mj.server.ws.Client
import mj.server.ws.MAX_MESSAGE_BYTES
import mj.server.ws.MessageCompression
import mj.shared.ApiError
import mj.shared.ClientMsg
import mj.shared.CreateInvitesRequest
import mj.shared.ErrorCode
import mj.shared.InvitesResponse
import mj.shared.MjJson
import mj.shared.RedeemRequest
import mj.shared.ServerMsg
import mj.shared.SessionRequest
import java.security.MessageDigest

private fun ApplicationCall.bearerToken(): String {
    val header = request.headers[HttpHeaders.Authorization].orEmpty()
    if (!header.startsWith("Bearer ", ignoreCase = true)) {
        throw RequestError(ErrorCode.INVALID_TOKEN, "登录凭据无效")
    }
    return header.substringAfter(' ').trim()
}

fun Application.gameServer(config: Config, factory: RoundFactory = LinshuiRounds(LinshuiScoring)) {
    val db = Database(config.db)
    val lifecycle = SupervisorJob()
    val background = CoroutineScope(lifecycle + Dispatchers.IO)
    // 停服时引擎先发 StopPreparing 再断开各连接，此时就停止后台任务，掉线宽限不会在停服途中到期计票。
    monitor.subscribe(ApplicationStopPreparing) { lifecycle.cancel() }
    monitor.subscribe(ApplicationStopping) { lifecycle.cancel() }
    monitor.subscribe(ApplicationStopped) { lifecycle.invokeOnCompletion { db.close() } }
    val accounts = Accounts(db)
    val store = RoomStore(db)
    val rooms = RoomManager(config, store, factory, background)

    install(ContentNegotiation) { json(MjJson) }
    install(WebSockets) {
        pingPeriodMillis = 15_000
        timeoutMillis = 45_000
        maxFrameSize = MAX_MESSAGE_BYTES.toLong()
        extensions { install(MessageCompression) }
    }
    install(StatusPages) {
        exception<RequestError> { call, e ->
            val status = if (e.error.code == ErrorCode.INVALID_TOKEN) HttpStatusCode.Unauthorized else HttpStatusCode.BadRequest
            call.respond(status, e.error)
        }
        exception<BadRequestException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, ApiError(ErrorCode.BAD_REQUEST, "请求格式错误"))
        }
    }
    routing {
        get("/api/health") { call.respondText("ok") }
        post("/api/redeem") {
            val request = call.receive<RedeemRequest>()
            call.respond(withContext(Dispatchers.IO) { accounts.redeem(request) })
        }
        post("/api/session") {
            val request = call.receive<SessionRequest>()
            call.respond(withContext(Dispatchers.IO) { accounts.session(request.token) })
        }
        get("/api/matches") {
            val token = call.bearerToken()
            call.respond(withContext(Dispatchers.IO) { store.matches(accounts.session(token).player.id) })
        }
        get("/api/matches/{roomId}") {
            val token = call.bearerToken()
            val id = call.parameters["roomId"]!!
            val detail = withContext(Dispatchers.IO) { store.match(accounts.session(token).player.id, id) }
            if (detail == null) {
                call.respond(HttpStatusCode.NotFound, ApiError(ErrorCode.ROOM_NOT_FOUND, "战绩不存在"))
            } else {
                call.respond(detail)
            }
        }
        post("/api/admin/invites") {
            val admin = config.adminToken
            val provided = call.request.headers["X-Admin-Token"].orEmpty()
            if (admin.isNullOrBlank() || !MessageDigest.isEqual(admin.toByteArray(), provided.toByteArray())) {
                call.respond(HttpStatusCode.Forbidden, ApiError(ErrorCode.INVALID_TOKEN, "无管理员权限"))
                return@post
            }
            val request = call.receive<CreateInvitesRequest>()
            call.respond(InvitesResponse(withContext(Dispatchers.IO) { accounts.invite(request.count) }))
        }
        webSocket("/ws") {
            val token = call.request.queryParameters["token"].orEmpty()
            val auth = try {
                withContext(Dispatchers.IO) { accounts.session(token) }
            } catch (e: RequestError) {
                // 先说明原因再断开，客户端据此回登录页，而不是无限重连。
                send(MjJson.encodeToString<ServerMsg>(ServerMsg.Error(e.error)))
                close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, e.error.message))
                return@webSocket
            }
            val client = Client(auth.player) { this@webSocket.cancel("连接已替换或无法及时发送") }
            val writer = launch {
                for (json in client.outbound) send(json)
            }
            try {
                withContext(Dispatchers.IO) { rooms.connect(client) }
                for (frame in incoming) {
                    val message = try {
                        require(frame is Frame.Text)
                        MjJson.decodeFromString<ClientMsg>(frame.readText())
                    } catch (_: IllegalArgumentException) {
                        client.send(ServerMsg.Error(ApiError(ErrorCode.BAD_REQUEST, "消息格式错误")))
                        continue
                    }
                    withContext(Dispatchers.IO) { rooms.receive(client, message) }
                }
            } finally {
                writer.cancel()
                extensionOrNull(MessageCompression)?.close()
                // 停服时会话的 finally 可能晚于 ApplicationStopped。清理任务随服务停止，
                // 已经开始的写入完成后再关闭数据库，重启时统一重置在线状态。
                withContext(NonCancellable) { background.launch { rooms.disconnect(client) }.join() }
            }
        }
    }
}
