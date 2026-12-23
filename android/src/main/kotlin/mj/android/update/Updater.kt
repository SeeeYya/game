package mj.android.update

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import mj.android.BuildConfig
import mj.shared.MjJson

/** 服务器上 app/version.json 的内容，由 tools/publish-apk.sh 生成。 */
@Serializable
data class Release(
    val versionCode: Int,
    val versionName: String,
    /** 低于此版本的 App 必须先更新，用于协议不兼容的改动。 */
    val minVersionCode: Int = 0,
    val file: String,
    val size: Long,
    val sha256: String,
    val notes: String = "",
)

enum class UpdateStep { IDLE, CHECKING, LATEST, CHECK_FAILED, AVAILABLE, DOWNLOADING, READY }

data class UpdateState(
    val step: UpdateStep = UpdateStep.IDLE,
    val release: Release? = null,
    val required: Boolean = false,
    val progress: Float = 0f,
    val error: String? = null,
    /** 本人在设置中点了检查，此时牌局中也弹窗。 */
    val asked: Boolean = false,
    val dismissed: Boolean = false,
    /** 下载完成后已自动打开过一次系统安装界面。 */
    val opened: Boolean = false,
)

private const val CHECK_INTERVAL_MILLIS = 60 * 60_000L

/** 检查、下载并校验新版本，安装由系统安装器完成。更新源固定为打包时的默认服务器，与登录页填写的地址无关。 */
class Updater internal constructor(
    private val app: Application,
    private val source: String,
    private val current: Int,
) : AndroidViewModel(app) {
    constructor(app: Application) : this(app, BuildConfig.DEFAULT_SERVER_URL, BuildConfig.VERSION_CODE)

    private val http = HttpClient(OkHttp) {
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = 15_000
            socketTimeoutMillis = 20_000
        }
    }
    private val mutable = MutableStateFlow(UpdateState())
    val state = mutable.asStateFlow()
    private var job: Job? = null
    private var checkedAt: Long? = null
    private var awaitingPermission = false

    /** 回到前台时调用，一小时内不重复检查。失败不提示，下次回到前台再试。 */
    fun autoCheck() {
        val last = checkedAt
        if (last == null || SystemClock.elapsedRealtime() - last > CHECK_INTERVAL_MILLIS) checkNow(asked = false)
    }

    fun checkNow(asked: Boolean = true) {
        // 已发现新版本时直接重新弹窗，不打断下载。
        if (state.value.release != null) {
            if (asked) mutable.update { it.copy(asked = true, dismissed = false) }
            return
        }
        if (job?.isActive == true) {
            if (asked) mutable.update { it.copy(asked = true) }
            return
        }
        mutable.value = UpdateState(UpdateStep.CHECKING, asked = asked)
        job = viewModelScope.launch {
            val release = try {
                val response = http.get("$source/app/version.json")
                check(response.status.isSuccess())
                MjJson.decodeFromString(Release.serializer(), response.bodyAsText())
            } catch (e: Exception) {
                ensureActive()
                mutable.update { it.copy(step = UpdateStep.CHECK_FAILED) }
                return@launch
            }
            checkedAt = SystemClock.elapsedRealtime()
            mutable.update {
                if (release.versionCode <= current) it.copy(step = UpdateStep.LATEST)
                else it.copy(step = UpdateStep.AVAILABLE, release = release, required = current < release.minVersionCode)
            }
        }
    }

    fun dismiss() = mutable.update { it.copy(asked = false, dismissed = !it.required) }

    fun download() {
        val release = state.value.release ?: return
        if (state.value.step != UpdateStep.AVAILABLE) return
        mutable.update { it.copy(step = UpdateStep.DOWNLOADING, progress = 0f, error = null) }
        job = viewModelScope.launch {
            val error = try {
                withContext(Dispatchers.IO) { fetch(release) }
                null
            } catch (e: Exception) {
                ensureActive()
                if (e is BadPackage) "安装包校验失败，请重新下载" else "下载失败，请检查网络后重试"
            }
            mutable.update {
                // 转到后台下载的，下完后重新提示安装。
                it.copy(step = if (error == null) UpdateStep.READY else UpdateStep.AVAILABLE, error = error, dismissed = false)
            }
        }
    }

    private class BadPackage : Exception()

    internal fun target(release: Release) = File(app.cacheDir, "updates/${release.versionCode}.apk")

    private suspend fun fetch(release: Release) {
        val target = target(release)
        val part = File(target.path + ".part")
        target.parentFile!!.mkdirs()
        target.parentFile!!.listFiles()?.filter { it != target }?.forEach { it.delete() }
        if (target.isFile && target.sha256() == release.sha256) return
        http.prepareGet("$source/app/${release.file}") {
            // 限速下载可能超过普通请求的时限，只在长时间收不到数据时中断。
            timeout { requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS }
        }.execute { response ->
            check(response.status.isSuccess())
            val body = response.bodyAsChannel()
            val buffer = ByteArray(64 * 1024)
            var done = 0L
            part.outputStream().use { out ->
                while (true) {
                    val count = body.readAvailable(buffer)
                    if (count < 0) break
                    out.write(buffer, 0, count)
                    done += count
                    if (done > release.size) throw BadPackage()
                    mutable.update { it.copy(progress = done.toFloat() / release.size) }
                }
            }
        }
        if (part.sha256() != release.sha256) {
            part.delete()
            throw BadPackage()
        }
        check(part.renameTo(target))
    }

    /** 打开系统安装界面，由系统核对签名。首次使用时先到系统设置允许本应用安装应用。 */
    fun install(context: Context) {
        val file = state.value.release?.let(::target) ?: return
        mutable.update { it.copy(opened = true, error = null) }
        // 缓存可能已被系统清理。
        if (!file.isFile) {
            mutable.update { it.copy(step = UpdateStep.AVAILABLE, opened = false, error = "安装包已被清理，请重新下载") }
            return
        }
        // 不交给系统安装器引导授权：横屏的 App 与竖屏的设置页来回切换时，部分系统的安装器会崩溃。
        if (!context.packageManager.canRequestPackageInstalls()) {
            try {
                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                awaitingPermission = true
                return
            } catch (e: ActivityNotFoundException) {
                // 系统没有单独的授权页，仍由安装器处理。
            }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: ActivityNotFoundException) {
            mutable.update { it.copy(error = "无法打开系统安装界面") }
        }
    }

    /** 从授权页返回后继续安装。 */
    fun resume(context: Context) {
        if (!awaitingPermission) return
        awaitingPermission = false
        if (context.packageManager.canRequestPackageInstalls()) install(context)
        else mutable.update { it.copy(error = "需要允许本应用安装应用，才能完成更新") }
    }

    override fun onCleared() = http.close()
}

private fun File.sha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
