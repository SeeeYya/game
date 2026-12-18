package mj.server

import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing

/** 服务端入口。任务卡 T3 实现完整功能。 */
fun main() {
    val port = System.getenv("MJ_PORT")?.toInt() ?: 8080
    embeddedServer(Netty, port = port, host = "0.0.0.0") {
        routing {
            get("/api/health") { call.respondText("ok") }
        }
    }.start(wait = true)
}
