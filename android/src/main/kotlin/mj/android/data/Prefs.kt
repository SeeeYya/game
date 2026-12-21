package mj.android.data

import android.content.Context
import mj.android.BuildConfig
import mj.shared.AuthResponse
import mj.shared.MjJson

enum class Voice(val label: String) { FEMALE("女声"), MALE("男声") }

class Prefs(context: Context) {
    private val prefs = context.getSharedPreferences("mahjong", Context.MODE_PRIVATE)

    val server: String get() = prefs.getString("server", null) ?: BuildConfig.DEFAULT_SERVER_URL
    val auth: AuthResponse?
        get() = prefs.getString("auth", null)?.let { MjJson.decodeFromString<AuthResponse>(it) }
    var musicEnabled: Boolean
        get() = prefs.getBoolean("musicEnabled", true)
        set(value) { prefs.edit().putBoolean("musicEnabled", value).apply() }
    var soundEnabled: Boolean
        get() = prefs.getBoolean("soundEnabled", true)
        set(value) { prefs.edit().putBoolean("soundEnabled", value).apply() }
    var voiceEnabled: Boolean
        get() = prefs.getBoolean("voiceEnabled", true)
        set(value) { prefs.edit().putBoolean("voiceEnabled", value).apply() }
    var voice: Voice
        get() {
            val name = prefs.getString("voice", null)
            return Voice.entries.find { it.name == name } ?: Voice.FEMALE
        }
        set(value) { prefs.edit().putString("voice", value.name).apply() }
    var vibrationEnabled: Boolean
        get() = prefs.getBoolean("vibrationEnabled", true)
        set(value) { prefs.edit().putBoolean("vibrationEnabled", value).apply() }

    // 地址和凭据一起写入，防止切换服务器后把旧 token 发给新地址。
    fun save(server: String, auth: AuthResponse?) {
        prefs.edit()
            .putString("server", server)
            .putString("auth", auth?.let { MjJson.encodeToString(AuthResponse.serializer(), it) })
            .apply()
    }
}
