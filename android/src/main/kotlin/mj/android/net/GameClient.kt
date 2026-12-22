package mj.android.net

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import mj.android.data.Prefs
import mj.android.data.Voice
import mj.rules.api.Action
import mj.shared.*
import java.net.URI
import java.util.UUID

internal fun serverAddress(input: String): String? {
    val value = input.trim().trimEnd('/')
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    return value.takeIf {
        uri.scheme in listOf("http", "https") && uri.host != null && uri.port <= 65535 &&
            uri.userInfo == null && uri.query == null && uri.fragment == null
    }
}

internal fun socketAddress(server: String, token: String) =
    server.replaceFirst("http", "ws") + "/ws?token=" + token.encodeURLParameter()

class GameClient(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)
    private val http = HttpClient(OkHttp) {
        install(ContentNegotiation) { json(MjJson) }
        install(WebSockets)
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = 15_000
        }
    }
    private fun initialState(server: String, connection: Connection) = ClientState(
        server, connection, musicEnabled = prefs.musicEnabled,
        soundEnabled = prefs.soundEnabled, voiceEnabled = prefs.voiceEnabled,
        voice = prefs.voice, vibrationEnabled = prefs.vibrationEnabled,
    )

    private val mutable = MutableStateFlow(initialState(prefs.server, Connection.OFFLINE))
    val state = mutable.asStateFlow()
    private var session: Job? = null
    private var historyRequest: Job? = null
    private var outgoing: Channel<ClientMsg>? = null
    /** 最近一次收到消息的时刻，包含设备休眠的时间。 */
    private var heardAt = 0L
    /** 已得到回应的最近一个 Ping 的发出时刻。 */
    private var answeredPing = 0L
    /** 每次变化都会放弃当前连接并立即重连。 */
    private val networkChanges = MutableStateFlow(0L)
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = networkChanges.update { it + 1 }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            updateNetwork(caps)
        }

        override fun onLost(network: Network) {
            updateNetwork(null)
            networkChanges.update { it + 1 }
        }
    }

    init {
        updateNetwork(connectivity.getNetworkCapabilities(connectivity.activeNetwork))
        connectivity.registerDefaultNetworkCallback(callback)
        restore()
    }

    private fun updateNetwork(caps: NetworkCapabilities?) {
        val type = when {
            caps == null -> "未连接"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "移动网络"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "以太网"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "其他"
        }
        mutable.update { it.copy(diagnostics = it.diagnostics.copy(network = type)) }
    }

    fun restore() {
        val token = prefs.auth?.token ?: return
        authenticate(prefs.server, null, token)
    }

    fun login(address: String, request: RedeemRequest) {
        val server = serverAddress(address) ?: return invalidAddress()
        prefs.save(server, prefs.auth.takeIf { server == prefs.server })
        authenticate(server, request, null)
    }

    private fun invalidAddress() {
        mutable.update { it.copy(notice = "请输入有效的 http 或 https 服务器地址") }
    }

    fun logout(address: String = state.value.server) {
        val server = serverAddress(address) ?: return invalidAddress()
        session?.cancel()
        historyRequest?.cancel()
        outgoing = null
        prefs.save(server, null)
        resetSession(server, Connection.OFFLINE)
    }

    fun setMusicEnabled(enabled: Boolean) {
        prefs.musicEnabled = enabled
        mutable.update { it.copy(musicEnabled = enabled) }
    }

    fun setSoundEnabled(enabled: Boolean) {
        prefs.soundEnabled = enabled
        mutable.update { it.copy(soundEnabled = enabled) }
    }

    fun setVoiceEnabled(enabled: Boolean) {
        prefs.voiceEnabled = enabled
        mutable.update { it.copy(voiceEnabled = enabled) }
    }

    fun setVoice(voice: Voice) {
        prefs.voice = voice
        mutable.update { it.copy(voice = voice) }
    }

    fun setVibrationEnabled(enabled: Boolean) {
        prefs.vibrationEnabled = enabled
        mutable.update { it.copy(vibrationEnabled = enabled) }
    }

    // 诊断覆盖本次启动，退出登录只中止当前重连计时，保留采样、历史与本机设置。
    private fun resetSession(server: String, connection: Connection) {
        mutable.update {
            initialState(server, connection).copy(diagnostics = it.diagnostics.copy(disconnectedAt = null))
        }
    }

    private fun authenticate(server: String, request: RedeemRequest?, token: String?) {
        session?.cancel()
        resetSession(server, Connection.AUTHENTICATING)
        session = viewModelScope.launch {
            val auth = try {
                val response = if (request == null) {
                    http.post("$server/api/session") {
                        contentType(ContentType.Application.Json)
                        setBody(SessionRequest(requireNotNull(token)))
                    }
                } else {
                    http.post("$server/api/redeem") {
                        contentType(ContentType.Application.Json)
                        setBody(request)
                    }
                }
                val body = response.bodyAsText()
                if (!response.status.isSuccess()) {
                    val error = MjJson.decodeFromString<ApiError>(body)
                    if (error.code == ErrorCode.INVALID_TOKEN) prefs.save(server, null)
                    mutable.update {
                        it.copy(connection = Connection.OFFLINE, notice = error.display(), canRestore = prefs.auth != null)
                    }
                    return@launch
                }
                MjJson.decodeFromString<AuthResponse>(body)
            } catch (e: Exception) {
                ensureActive()
                mutable.update {
                    it.copy(connection = Connection.OFFLINE, notice = "登录失败，请检查地址和网络", canRestore = prefs.auth != null)
                }
                return@launch
            }
            ensureActive()
            prefs.save(server, auth)
            mutable.update { it.copy(connection = Connection.CONNECTING, player = auth.player) }
            networkChanges.collectLatest {
                if (state.value.connection == Connection.ONLINE) {
                    mutable.update { it.reconnecting(SystemClock.elapsedRealtime()) }
                }
                reconnect(server, auth.token)
            }
        }
    }

    fun showHistory(roomId: String?) {
        val token = prefs.auth?.token ?: return
        val current = state.value
        if (current.roomId != null || current.player == null) return
        historyRequest?.cancel()
        val loading = if (roomId == null) {
            MatchHistory()
        } else {
            MatchHistory(matches = current.history?.matches, roomId = roomId)
        }
        mutable.update { it.copy(history = loading) }
        historyRequest = viewModelScope.launch {
            val result = try {
                val path = roomId?.let { "/${it.encodeURLPathPart()}" }.orEmpty()
                val response = http.get("${current.server}/api/matches$path") { bearerAuth(token) }
                val body = response.bodyAsText()
                ensureActive()
                // 重连可能已把玩家带回牌桌，此时忽略迟到的响应。
                if (state.value.history != loading) return@launch
                if (!response.status.isSuccess()) {
                    val error = MjJson.decodeFromString<ApiError>(body)
                    if (error.code == ErrorCode.INVALID_TOKEN) {
                        logout()
                        mutable.update { it.copy(notice = error.display()) }
                        return@launch
                    }
                    loading.copy(error = error.display())
                } else if (roomId == null) {
                    loading.copy(matches = MjJson.decodeFromString<List<MatchSummary>>(body))
                } else {
                    loading.copy(detail = MjJson.decodeFromString<MatchDetail>(body))
                }
            } catch (e: Exception) {
                ensureActive()
                loading.copy(error = "战绩加载失败，请检查网络后重试")
            }
            mutable.update { if (it.history == loading) it.copy(history = result) else it }
        }
    }

    fun backFromHistory() {
        historyRequest?.cancel()
        mutable.update { state ->
            val history = state.history
            state.copy(history = if (history?.roomId != null) MatchHistory(history.matches) else null)
        }
    }

    private suspend fun reconnect(server: String, token: String) {
        val url = socketAddress(server, token)
        var failures = 0
        var drops = 0
        while (currentCoroutineContext().isActive) {
            var welcomedAt: Long? = null
            try {
                val socket = http.webSocketSession(url)
                try {
                    val first = withTimeout(15_000) { socket.receiveMessage() }
                    if (first !is ServerMsg.Welcome) {
                        if (first is ServerMsg.Error) receive(first)
                        error("Expected Welcome")
                    }
                    welcomedAt = SystemClock.elapsedRealtime()
                    exchange(socket, first)
                } finally {
                    socket.cancel()
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
            } finally {
                outgoing = null
                if (currentCoroutineContext().isActive) {
                    mutable.update { it.reconnecting(SystemClock.elapsedRealtime()) }
                }
            }
            if (welcomedAt == null) failures++ else {
                failures = 0
                drops = if (SystemClock.elapsedRealtime() - welcomedAt < STABLE_MILLIS) drops + 1 else 0
            }
            // 凭据失效时旧服务端直接断开而不发 Error，连续握手失败后核实一次，避免无限重连。
            if (failures == SESSION_CHECK_FAILURES && sessionRevoked(server, token)) return expire()
            // 断线后先立即重连一次。若每次刚连上就断开（例如解析不了新版服务端的消息），同样逐次退避。
            delay(backoffMillis(maxOf(failures, drops - 1)))
        }
    }

    /** 只有服务端明确返回 401 才视为凭据失效，网络错误等情况继续重连。 */
    private suspend fun sessionRevoked(server: String, token: String): Boolean = try {
        http.post("$server/api/session") {
            contentType(ContentType.Application.Json)
            setBody(SessionRequest(token))
        }.status == HttpStatusCode.Unauthorized
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        false
    }

    // 回到登录页并清除凭据。logout 会取消当前会话协程，调用后不得再挂起。
    private fun expire() {
        logout()
        mutable.update { it.copy(notice = ApiError(ErrorCode.INVALID_TOKEN, "").display()) }
    }

    private fun receive(message: ServerMsg) {
        if (message is ServerMsg.Pong) answeredPing = message.clientTime
        if (message is ServerMsg.Error && message.error.code == ErrorCode.INVALID_TOKEN) expire()
        else mutable.update { it.reduce(message, SystemClock.elapsedRealtime()) }
    }

    private suspend fun WebSocketSession.receiveMessage(): ServerMsg {
        while (true) {
            val frame = incoming.receive()
            if (frame is Frame.Text) return decodeFrame(frame.readText())
        }
    }

    // 收发和界面事件在主协程上串行更新，断线后只保留尚未确认的 Play。
    private suspend fun exchange(socket: WebSocketSession, first: ServerMsg.Welcome) = coroutineScope {
        val queue = Channel<ClientMsg>(Channel.BUFFERED)
        outgoing = queue
        heardAt = SystemClock.elapsedRealtime()
        mutable.update { it.reduce(first, heardAt) }
        state.value.pending?.let { queue.send(it.message) }
        launch {
            for (message in queue) {
                socket.send(Frame.Text(MjJson.encodeToString(ClientMsg.serializer(), message)))
            }
        }
        launch {
            while (isActive) {
                // 服务端原样回显 clientTime，使用单调时钟避免设备对时影响往返延迟。
                queue.send(ClientMsg.Ping(SystemClock.elapsedRealtime()))
                delay(15_000)
            }
        }
        while (isActive) {
            val message = withTimeout(IDLE_TIMEOUT_MILLIS) { socket.receiveMessage() }
            heardAt = SystemClock.elapsedRealtime()
            receive(message)
        }
    }

    /**
     * 回到前台时确认连接。在后台期间连接可能早已断开而本机不知情，只靠空闲超时的话，
     * 牌桌会一直停在离开时的画面。
     */
    fun checkConnection() {
        val queue = outgoing
        val idle = SystemClock.elapsedRealtime() - heardAt
        if (queue != null && idle < IDLE_TIMEOUT_MILLIS) probe(queue) else networkChanges.update { it + 1 }
    }

    private fun probe(queue: Channel<ClientMsg>) {
        val sentAt = SystemClock.elapsedRealtime()
        queue.trySend(ClientMsg.Ping(sentAt))
        viewModelScope.launch {
            delay(PROBE_TIMEOUT_MILLIS)
            if (outgoing === queue && answeredPing < sentAt) networkChanges.update { it + 1 }
        }
    }

    fun dismissNotice() = mutable.update { it.copy(notice = null) }

    fun send(message: ClientMsg) {
        if (message == ClientMsg.LeaveRoom && state.value.room?.status == RoomStatus.FINISHED) {
            mutable.update { it.copy(room = null, roomId = null, pending = null) }
            return
        }
        val queue = outgoing
        if (queue?.trySend(message)?.isSuccess != true) {
            mutable.update { it.copy(notice = "连接暂不可用，请稍后重试") }
        } else if (message is ClientMsg.Play) {
            mutable.update { it.copy(pending = PendingPlay(message)) }
            // 连接若已失效，重连后会自动重发这次操作。
            probe(queue)
            // 服务端异常时可能永远收不到 ActionResult，超时后放开操作。
            viewModelScope.launch {
                delay(PENDING_TIMEOUT_MILLIS)
                mutable.update { it.expirePending(message.actionId) }
            }
        }
    }

    fun play(roundNo: Int, decisionId: Int, action: Action) {
        val round = state.value.room?.round ?: return
        if (roundNo != round.roundNo || decisionId != round.decisionId ||
            action !in round.legal || state.value.pending != null) return
        send(ClientMsg.Play(UUID.randomUUID().toString(), roundNo, decisionId, action))
    }

    override fun onCleared() {
        connectivity.unregisterNetworkCallback(callback)
        http.close()
    }
}
