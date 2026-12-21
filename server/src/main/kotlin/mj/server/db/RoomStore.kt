package mj.server.db

import mj.server.room.RoomState
import mj.shared.MatchDetail
import mj.shared.MatchSummary
import mj.shared.MjJson
import mj.shared.ServerMsg.ActionResult
import java.sql.Connection

internal data class RecordedAction(val playerId: String, val result: ActionResult)

internal class RoomStore(private val db: Database) {
    fun activeRooms(): List<RoomState> = db.read {
        query("SELECT json FROM rooms WHERE status <> 'FINISHED'") { it.getString(1) }
    }.map { MjJson.decodeFromString(it) }

    fun load(id: String): RoomState {
        val json = db.read {
            query("SELECT json FROM rooms WHERE id = ?", id) { it.getString(1) }.singleOrNull()
        } ?: error("房间不存在：$id")
        return MjJson.decodeFromString(json)
    }

    fun matches(playerId: String): List<MatchSummary> = db.read {
        query(
            """SELECT m.json FROM match_players p JOIN matches m ON m.room_id = p.room_id
               WHERE p.player_id = ? ORDER BY m.started_at DESC, m.rowid DESC LIMIT 50""",
            playerId,
        ) { it.getString(1) }
    }.map { MjJson.decodeFromString(it) }

    fun match(playerId: String, roomId: String): MatchDetail? {
        // 同一读事务内取摘要和结算，避免恰逢结算或管理员关房时读到不同版本。
        val (summary, results) = db.transaction {
            val json = query(
                """SELECT m.json FROM match_players p JOIN matches m ON m.room_id = p.room_id
                   WHERE p.player_id = ? AND p.room_id = ?""",
                playerId, roomId,
            ) { it.getString(1) }.singleOrNull() ?: return@transaction null
            val rounds = query(
                "SELECT json FROM round_results WHERE room_id = ? ORDER BY round_no", roomId,
            ) { it.getString(1) }
            json to rounds
        } ?: return null
        return MatchDetail(MjJson.decodeFromString(summary), results.map { MjJson.decodeFromString(it) })
    }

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
            if (before.status != after.status || before.startedAt != after.startedAt ||
                before.totalRounds != after.totalRounds
            ) {
                after.matchSummary()?.let { saveMatch(it, first = before.startedAt == null) }
            }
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

    private fun Connection.saveMatch(summary: MatchSummary, first: Boolean) {
        val json = MjJson.encodeToString(summary)
        if (first) {
            update(
                "INSERT INTO matches(room_id, started_at, json) VALUES (?, ?, ?)",
                summary.roomId, summary.startedAt, json,
            )
            for (player in summary.players) {
                update("INSERT INTO match_players(player_id, room_id) VALUES (?, ?)", player.id, summary.roomId)
            }
        } else {
            check(update("UPDATE matches SET json = ? WHERE room_id = ?", json, summary.roomId) == 1)
        }
    }

    fun closeRoom(id: String) {
        while (true) {
            val room = load(id)
            if (room.finished || save(room, room.finish().copy(version = room.version + 1), admin = true)) return
        }
    }

    fun adminClosed(): List<String> = db.read {
        query("SELECT id FROM rooms WHERE admin_closed = 1") { it.getString(1) }
    }
}
