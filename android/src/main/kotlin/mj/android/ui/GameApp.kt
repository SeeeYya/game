package mj.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay
import mj.android.net.ClientState
import mj.android.net.Connection
import mj.android.net.name
import mj.android.ui.tiles.TileFace
import mj.rules.api.Action
import mj.rules.api.Tile
import mj.shared.*

@Composable
fun GameApp(
    state: ClientState,
    send: (ClientMsg) -> Unit,
    play: (Int, Int, Action) -> Unit,
    login: (String, RedeemRequest) -> Unit,
    restore: () -> Unit,
    logout: (String) -> Unit,
    dismiss: () -> Unit,
    showHistory: (String?) -> Unit,
    backFromHistory: () -> Unit,
) {
    MaterialTheme(colorScheme = lightColorScheme(primary = Jade, surface = Paper, onSurface = Ink)) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Dark).displayCutoutPadding()) {
            // 给小屏手机留足十四张手牌的宽度，平板按同一桌面比例放大。
            val scale = minOf(maxWidth.value / 820, maxHeight.value / 390)
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density * scale, density.fontScale.coerceAtMost(1.12f))) {
                Box(Modifier.fillMaxSize()) {
                    if (state.room?.status != RoomStatus.PLAYING) Landscape()
                    if (state.player == null) Login(state, login, restore)
                    else Home(state, send, play, logout, showHistory, backFromHistory)
                    state.notice?.let { message ->
                        LaunchedEffect(message) {
                            delay(4200)
                            dismiss()
                        }
                        Label(message, 15, Gold, true, Modifier.align(Alignment.TopCenter)
                            .padding(top = 47.dp).widthIn(max = 560.dp)
                            .panel().clickable(onClick = dismiss).padding(14.dp, 9.dp), lines = 3)
                    }
                }
            }
        }
    }
}

@Composable
private fun Home(
    state: ClientState,
    send: (ClientMsg) -> Unit,
    play: (Int, Int, Action) -> Unit,
    logout: (String) -> Unit,
    showHistory: (String?) -> Unit,
    backFromHistory: () -> Unit,
) {
    val room = state.room
    val archive = state.history
    var settings by remember { mutableStateOf(false) }
    var roundHistory by remember(state.roomId, room?.status) { mutableStateOf(false) }
    var vote by remember(state.roomId, room?.dissolve) { mutableStateOf(room?.dissolve != null) }
    val finished = room?.status == RoomStatus.FINISHED
    val settling = room?.status == RoomStatus.BETWEEN_ROUNDS || finished
    BackHandler(roundHistory) { roundHistory = false }
    BackHandler(archive != null, onBack = backFromHistory)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(Dark).padding(horizontal = 16.dp).height(44.dp),
            verticalAlignment = Alignment.CenterVertically) {
            TileFace(Tile.ZHONG, 19.dp)
            Spacer(Modifier.width(9.dp))
            Label(when {
                archive?.roomId != null -> "战绩详情"
                archive != null -> "我的战绩"
                roundHistory -> "本场战绩"
                finished -> "总排名"
                settling -> "本局结算"
                state.roomId != null -> "房间"
                else -> "邻水麻将"
            }, 18, Gold, true)
            Spacer(Modifier.width(12.dp))
            when {
                state.roomId != null -> RoomNumber(state.roomId)
                archive?.roomId != null -> {
                    RoomNumber(archive.roomId)
                    archive.detail?.summary?.let {
                        Label("${it.dateLabel()}    ${it.roundsPlayed}/${it.totalRounds} 局    ${it.statusLabel()}",
                            13, Mist, modifier = Modifier.padding(start = 10.dp))
                    }
                }
                archive == null -> Label("${state.lobby.onlineCount} 人在线", 13, Mint)
            }
            Spacer(Modifier.weight(1f))
            if (room != null) {
                if (roundHistory) Link("返回", Gold) { roundHistory = false }
                else if (!settling && (room.history.isNotEmpty() || room.round != null)) Link("战绩") { roundHistory = true }
                if (!finished && room.status != RoomStatus.WAITING) {
                    Link(if (room.dissolve == null) "解散" else "投票中", Gold) { vote = true }
                }
                if (!finished && room.status != RoomStatus.PLAYING) {
                    Link("离座") { send(ClientMsg.LeaveRoom) }
                }
            } else if (archive != null) {
                Link(if (archive.roomId == null) "返回大厅" else "返回列表", Gold, backFromHistory)
            } else {
                if (state.roomId == null) Link("战绩", Gold) { showHistory(null) }
                Avatar(state.player!!.avatar, 27.dp)
                Label(state.player.nickname, 14, modifier = Modifier.padding(start = 7.dp).widthIn(max = 130.dp))
            }
            Spacer(Modifier.width(12.dp))
            ConnectionLabel(state)
            Link("设置") { settings = true }
        }
        when {
            archive != null -> HistoryPage(archive, requireNotNull(state.player).id, showHistory)
            state.roomId == null -> Lobby(state.lobby, send)
            room == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { Label("正在恢复房间…") }
            roundHistory || settling -> Settlement(room, roundHistory, send)
            room.status == RoomStatus.WAITING -> Waiting(room, send)
            room.round != null -> Table(room, requireNotNull(room.round),
                state.pending == null && state.connection == Connection.ONLINE, play)
        }
    }
    if (settings) Settings(state.server, logout) { settings = false }
    if (vote && room != null && !finished) Vote(room, send) { vote = false }
}

@Composable
fun ConnectionLabel(state: ClientState) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val online = state.connection == Connection.ONLINE
        Box(Modifier.size(7.dp).background(if (online) Mint else Gold, CircleShape))
        val latency = if (online && state.latency != null) "  ${state.latency} ms" else ""
        Label(state.connection.label + latency, 12, Mist)
    }
}

@Composable
private fun Settings(server: String, logout: (String) -> Unit, close: () -> Unit) {
    var address by remember { mutableStateOf(server) }
    Dialog(close) {
        Column(Modifier.background(Paper, Corners).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Label("设置", 20, Ink, true)
            Field("服务器地址", address, { address = it })
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Link("取消", Ink, close)
                Pill(if (server == address) "退出登录" else "保存地址并退出", fill = Jade, ink = Paper) {
                    close()
                    logout(address)
                }
            }
        }
    }
}

@Composable
private fun Vote(room: RoomView, send: (ClientMsg) -> Unit, close: () -> Unit) {
    Dialog(close) {
        Column(Modifier.background(Paper, Corners).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val vote = room.dissolve
            Label(if (vote == null) "发起解散投票？" else "${room.name(vote.requestedBy)} 申请解散", 19, Ink, true)
            vote?.votes?.forEachIndexed { seat, answer ->
                val status = when (answer) {
                    true -> "同意"
                    false -> "反对"
                    null -> if (room.seats[seat]?.online == true) "待表态" else "离线"
                }
                Label("${room.name(seat)}   $status", color = Ink)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Link("关闭", Ink, close)
                if (vote == null || room.mySeat?.let { vote.votes[it] } == null) {
                    if (vote != null) Pill("反对", fill = Red, ink = Paper) {
                        send(ClientMsg.VoteDissolve(false))
                        close()
                    }
                    Pill(if (vote == null) "发起投票" else "同意", fill = Jade, ink = Paper) {
                        send(ClientMsg.VoteDissolve(true))
                        close()
                    }
                }
            }
        }
    }
}
