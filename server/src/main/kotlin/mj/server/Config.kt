package mj.server

data class Config(
    val port: Int = 8080,
    val db: String = "./data/mj.db",
    val adminToken: String? = null,
    val bots: Boolean = false,
    val botDelayMs: Long = 800,
    /** 掉线后投票仍等该玩家表态的时间。 */
    val voteGraceMs: Long = 60_000,
) {
    init {
        require(port in 1..65535 && botDelayMs >= 0 && voteGraceMs >= 0)
    }

    companion object {
        fun fromEnv() = Config(
            port = System.getenv("MJ_PORT")?.toInt() ?: 8080,
            db = System.getenv("MJ_DB") ?: "./data/mj.db",
            adminToken = System.getenv("MJ_ADMIN_TOKEN"),
            bots = System.getenv("MJ_BOTS").toBoolean(),
            botDelayMs = System.getenv("MJ_BOT_DELAY_MS")?.toLong() ?: 800,
            voteGraceMs = System.getenv("MJ_VOTE_GRACE_MS")?.toLong() ?: 60_000,
        )
    }
}
