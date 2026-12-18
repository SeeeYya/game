package mj.server.db

import mj.server.room.RoomState
import mj.shared.MjJson
import mj.shared.ServerMsg.ActionResult

internal data class RecordedAction(val playerId: String, val result: ActionResult)

internal class RoomStore(private val db: Database) {
    fun activeRooms(): List<RoomState> = db.read {
        query("SELECT json FROM rooms WHERE status <> 'FINISHED'") { it.getString(1) }
    }.map { MjJson.decodeFromString(it) }

    fun insert(room: RoomState): Boolean {
        val json = MjJson.encodeToString(room)
        return db.transaction {
            update(
                "INSERT OR IGNORE INTO rooms(id, version, status, json) VALUES (?, ?, ?, ?)",
                room.id, room.version, room.status.name, json,
            ) == 1
        }
    }

    /** 已离桌的玩家也可能重发最后一手。仍在房间时严格使用房间内的去重键。 */
    fun action(roomId: String?, playerId: String, actionId: String): RecordedAction? {
        val row = db.read {
            val select = "SELECT player_id, json FROM processed_actions WHERE action_id = ?"
            val filter = if (roomId != null) "AND room_id = ?" else "AND player_id = ?"
            query("$select $filter ORDER BY rowid DESC LIMIT 1", actionId, roomId ?: playerId) {
                it.getString(1) to it.getString(2)
            }.singleOrNull()
        } ?: return null
        return RecordedAction(row.first, MjJson.decodeFromString(row.second))
    }

    /** CLI 可在另一进程关房。版本检查和写入同一条 SQL，避免覆盖已关房的快照。 */
    fun save(before: RoomState, after: RoomState, action: RecordedAction? = null, admin: Boolean = false): Boolean {
        val json = MjJson.encodeToString(after)
        val result = after.history.lastOrNull()?.takeIf { after.history.size > before.history.size }
        return db.transaction {
            val changed = update(
                """UPDATE rooms SET version = ?, status = ?, json = ?, admin_closed = ?
                   WHERE id = ? AND version = ? AND status <> 'FINISHED'""",
                after.version, after.status.name, json, if (admin) 1 else 0, after.id, before.version,
            )
            if (changed == 0) return@transaction false
            if (action != null) {
                update(
                    "INSERT INTO processed_actions(room_id, action_id, player_id, json) VALUES (?, ?, ?, ?)",
                    after.id, action.result.actionId, action.playerId, MjJson.encodeToString(action.result),
                )
            }
            if (result != null) {
                update(
                    "INSERT INTO round_results(room_id, round_no, seed, json) VALUES (?, ?, ?, ?)",
                    after.id, result.roundNo, after.seeds.last(), MjJson.encodeToString(result),
                )
            }
            true
        }
    }

    fun closeRoom(id: String) {
        while (true) {
            val json = db.read {
                query("SELECT json FROM rooms WHERE id = ?", id) { it.getString(1) }.singleOrNull()
            } ?: error("房间不存在：$id")
            val room = MjJson.decodeFromString<RoomState>(json)
            if (room.finished || save(room, room.finish().copy(version = room.version + 1), admin = true)) return
        }
    }

    fun adminClosed(): List<String> = db.read {
        query("SELECT id FROM rooms WHERE admin_closed = 1") { it.getString(1) }
    }
}
