package mj.server

import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import mj.server.auth.Accounts
import mj.server.db.Database
import mj.server.db.RoomStore

fun main(args: Array<String>) {
    val config = Config.fromEnv()
    if (args.isEmpty()) {
        embeddedServer(Netty, port = config.port, host = "0.0.0.0") {
            gameServer(config)
        }.start(wait = true)
        return
    }

    val usage = "用法：invite <n> | backup <path> | close-room <roomId>"
    require(args.size == 2) { usage }
    Database(config.db).use { db ->
        when (args[0]) {
            "invite" -> Accounts(db).invite(args[1].toInt()).forEach(::println)
            "backup" -> db.backup(args[1])
            "close-room" -> RoomStore(db).closeRoom(args[1])
            else -> error(usage)
        }
    }
}
