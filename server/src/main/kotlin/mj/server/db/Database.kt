package mj.server.db

import java.io.Closeable
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet

/** 一个进程共用一个 JDBC 连接。锁内只执行 SQL，牌局计算和网络收发在锁外。 */
class Database(path: String) : Closeable {
    private val connection: Connection

    init {
        File(path).absoluteFile.parentFile.mkdirs()
        connection = DriverManager.getConnection("jdbc:sqlite:$path")
        connection.createStatement().use { statement ->
            statement.execute("PRAGMA busy_timeout = 5000")
            statement.execute("PRAGMA journal_mode = WAL")
            statement.execute("PRAGMA foreign_keys = ON")
            statement.executeUpdate(
                """CREATE TABLE IF NOT EXISTS players (
                    id TEXT PRIMARY KEY, nickname TEXT NOT NULL, avatar INTEGER NOT NULL
                )"""
            )
            statement.executeUpdate(
                """CREATE TABLE IF NOT EXISTS sessions (
                    token_hash BLOB PRIMARY KEY, player_id TEXT NOT NULL REFERENCES players(id)
                )"""
            )
            statement.executeUpdate(
                """CREATE TABLE IF NOT EXISTS invites (
                    code TEXT PRIMARY KEY, redeemed_by TEXT REFERENCES players(id)
                )"""
            )
            statement.executeUpdate(
                """CREATE TABLE IF NOT EXISTS rooms (
                    id TEXT PRIMARY KEY, version INTEGER NOT NULL, status TEXT NOT NULL,
                    json TEXT NOT NULL, admin_closed INTEGER NOT NULL DEFAULT 0
                )"""
            )
            statement.executeUpdate("CREATE INDEX IF NOT EXISTS closed_rooms ON rooms(id) WHERE admin_closed = 1")
            statement.executeUpdate(
                """CREATE TABLE IF NOT EXISTS matches (
                    room_id TEXT PRIMARY KEY REFERENCES rooms(id), started_at INTEGER NOT NULL,
                    json TEXT NOT NULL
                )"""
            )
            statement.executeUpdate(
                """CREATE TABLE IF NOT EXISTS match_players (
                    player_id TEXT NOT NULL, room_id TEXT NOT NULL REFERENCES matches(room_id),
                    PRIMARY KEY (player_id, room_id)
                )"""
            )
            statement.executeUpdate(
                """CREATE TABLE IF NOT EXISTS round_results (
                    room_id TEXT NOT NULL REFERENCES rooms(id), round_no INTEGER NOT NULL,
                    seed INTEGER NOT NULL, json TEXT NOT NULL, PRIMARY KEY (room_id, round_no)
                )"""
            )
            statement.executeUpdate(
                """CREATE TABLE IF NOT EXISTS processed_actions (
                    room_id TEXT NOT NULL REFERENCES rooms(id), action_id TEXT NOT NULL,
                    player_id TEXT NOT NULL, json TEXT NOT NULL, PRIMARY KEY (room_id, action_id)
                )"""
            )
            statement.executeUpdate(
                "CREATE INDEX IF NOT EXISTS player_actions ON processed_actions(player_id, action_id)"
            )
        }
    }

    @Synchronized
    fun <T> read(block: Connection.() -> T): T = connection.block()

    @Synchronized
    fun <T> transaction(block: Connection.() -> T): T {
        connection.autoCommit = false
        try {
            val value = connection.block()
            connection.commit()
            return value
        } catch (failure: Throwable) {
            connection.rollback()
            throw failure
        } finally {
            connection.autoCommit = true
        }
    }

    fun backup(path: String) {
        File(path).absoluteFile.parentFile.mkdirs()
        read { update("VACUUM INTO ?", path) }
    }

    @Synchronized
    override fun close() = connection.close()
}

private fun Connection.bound(sql: String, args: Array<out Any>) =
    prepareStatement(sql).apply { args.forEachIndexed { index, arg -> setObject(index + 1, arg) } }

fun Connection.update(sql: String, vararg args: Any): Int =
    bound(sql, args).use(PreparedStatement::executeUpdate)

fun <T> Connection.query(sql: String, vararg args: Any, map: (ResultSet) -> T): List<T> =
    bound(sql, args).use { statement ->
        statement.executeQuery().use { rows ->
            buildList { while (rows.next()) add(map(rows)) }
        }
    }
