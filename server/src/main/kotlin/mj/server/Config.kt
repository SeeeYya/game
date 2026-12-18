package mj.server

data class Config(
    val port: Int = 8080,
    val db: String = "./data/mj.db",
    val adminToken: String? = null,
    val bots: Boolean = false,
    val botDelayMs: Long = 800,
) {
    init {
        require(port in 1..65535 && botDelayMs >= 0)
    }

    companion object {
        fun fromEnv() = Config(
            port = System.getenv("MJ_PORT")?.toInt() ?: 8080,
            db = System.getenv("MJ_DB") ?: "./data/mj.db",
            adminToken = System.getenv("MJ_ADMIN_TOKEN"),
            bots = System.getenv("MJ_BOTS").toBoolean(),
            botDelayMs = System.getenv("MJ_BOT_DELAY_MS")?.toLong() ?: 800,
        )
    }
}
