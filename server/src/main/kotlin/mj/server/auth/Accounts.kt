package mj.server.auth

import mj.server.db.Database
import mj.server.db.query
import mj.server.db.update
import mj.shared.ApiError
import mj.shared.AuthResponse
import mj.shared.ErrorCode
import mj.shared.PlayerInfo
import mj.shared.RedeemRequest
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

private const val ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
private const val CODE_LENGTH = 8

class RequestError(code: ErrorCode, message: String) : RuntimeException(message) {
    val error = ApiError(code, message)
}

class Accounts(private val db: Database) {
    private val random = SecureRandom()

    fun invite(count: Int): List<String> {
        if (count <= 0) throw RequestError(ErrorCode.BAD_REQUEST, "邀请码数量必须为正数")
        return db.transaction {
            buildList {
                while (size < count) {
                    val code = buildString {
                        repeat(CODE_LENGTH) { append(ALPHABET[random.nextInt(ALPHABET.length)]) }
                    }
                    if (update("INSERT OR IGNORE INTO invites(code) VALUES (?)", code) == 1) add(code)
                }
            }
        }
    }

    fun redeem(request: RedeemRequest): AuthResponse {
        val name = request.nickname.trim()
        if (name.codePointCount(0, name.length) !in 1..12 || request.avatar !in 0..7) {
            throw RequestError(ErrorCode.BAD_REQUEST, "昵称需为 1～12 字，头像编号需为 0～7")
        }
        val player = PlayerInfo(UUID.randomUUID().toString(), name, request.avatar)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        db.transaction {
            update("INSERT INTO players VALUES (?, ?, ?)", player.id, name, player.avatar)
            val used = update(
                "UPDATE invites SET redeemed_by = ? WHERE code = ? AND redeemed_by IS NULL",
                player.id, request.code.trim().uppercase(),
            )
            if (used != 1) throw RequestError(ErrorCode.INVALID_INVITE, "邀请码无效或已使用")
            update("INSERT INTO sessions VALUES (?, ?)", hash(token), player.id)
        }
        return AuthResponse(player, token)
    }

    fun session(token: String): AuthResponse {
        val player = db.read {
            query(
                """SELECT p.* FROM players p JOIN sessions s ON p.id = s.player_id
                   WHERE s.token_hash = ?""",
                hash(token),
            ) { PlayerInfo(it.getString("id"), it.getString("nickname"), it.getInt("avatar")) }.singleOrNull()
        } ?: throw RequestError(ErrorCode.INVALID_TOKEN, "登录凭据无效")
        return AuthResponse(player, token)
    }

    private fun hash(token: String) = MessageDigest.getInstance("SHA-256").digest(token.toByteArray())
}
