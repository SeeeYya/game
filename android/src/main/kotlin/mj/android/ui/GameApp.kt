package mj.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay
import mj.android.R
import mj.android.data.Voice
import mj.android.net.ClientState
import mj.android.net.Connection
import mj.android.net.name
import mj.android.ui.tiles.TileFace
import mj.android.update.UpdateState
import mj.rules.api.Action
import mj.rules.api.Tile
import mj.shared.*

/** 只创建一次。Compose 按引用比较配色，若每次更新都新建，整个界面都会跟着重新执行。 */
private val Scheme = darkColorScheme(primary = Mint, surface = Dark, onSurface = Paper)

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
    setMusicEnabled: (Boolean) -> Unit,
    setSoundEnabled: (Boolean) -> Unit,
    setVoiceEnabled: (Boolean) -> Unit,
    setVoice: (Voice) -> Unit,
    setVibrationEnabled: (Boolean) -> Unit,
    update: UpdateState = UpdateState(),
    checkUpdate: () -> Unit = {},
    downloadUpdate: () -> Unit = {},
    installUpdate: () -> Unit = {},
    dismissUpdate: () -> Unit = {},
) {
    MaterialTheme(colorScheme = Scheme) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Dark).displayCutoutPadding()) {
            // 给小屏手机留足十四张手牌的宽度，平板按同一桌面比例放大。
            val scale = minOf(maxWidth.value / 820, maxHeight.value / 390)
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density * scale, density.fontScale.coerceAtMost(1.12f))) {
                Box(Modifier.fillMaxSize()) {
                    if (state.room?.status != RoomStatus.PLAYING) Landscape(dimmed = state.player != null)
                    if (state.player == null) Login(state, login, restore)
                    else Home(state, send, play, logout, showHistory, backFromHistory,
                        setMusicEnabled, setSoundEnabled, setVoiceEnabled, setVoice, setVibrationEnabled, update, checkUpdate)
                    if (update.visible(state)) UpdateDialog(update, downloadUpdate, installUpdate, dismissUpdate)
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
    setMusicEnabled: (Boolean) -> Unit,
    setSoundEnabled: (Boolean) -> Unit,
    setVoiceEnabled: (Boolean) -> Unit,
    setVoice: (Voice) -> Unit,
    setVibrationEnabled: (Boolean) -> Unit,
    update: UpdateState,
    checkUpdate: () -> Unit,
) {
    // 进入界面前已有的终局画面视为播过，避免重建界面时重放。
    var played by remember { mutableLongStateOf(state.finale?.id ?: 0) }
    val finale = state.finale?.takeIf { it.id > played && it.room.roomId == state.roomId }
    LaunchedEffect(finale?.id) {
        if (finale != null) {
            delay(FINALE_MILLIS)
            played = finale.id
        }
    }
    val room = finale?.room ?: state.room
    val archive = state.history
    var settings by remember { mutableStateOf<SettingsPage?>(null) }
    var roundHistory by remember(state.roomId, room?.status) { mutableStateOf(false) }
    // 有投票待本人表态时弹出。已表态者可从标题栏查看进度，投票结束时自动关闭。
    val awaiting = room?.awaitsMyVote() == true
    var vote by remember(state.roomId, awaiting, room?.dissolve == null, room?.extend == null) { mutableStateOf(awaiting) }
    val finished = room?.status == RoomStatus.FINISHED
    val settling = room?.status == RoomStatus.BETWEEN_ROUNDS || finished
    if (room != null && !finished) KeepScreenOn(room.version)
    BackHandler(roundHistory) { roundHistory = false }
    BackHandler(archive != null, onBack = backFromHistory)
    val table = room?.round?.takeIf { archive == null && !roundHistory && !settling }
    val edges = cutoutEdges()
    var watching by rememberWatching(room, state.connection == Connection.ONLINE && !state.resync, state.connectionId) {
        send(ClientMsg.Watch(it))
    }
    val options = table?.watchable().orEmpty()
    val turn = rememberSeatTurn(room?.roomId to room?.roundNo, room?.mySeat, table?.let { it.seenFrom(watching ?: it.mySeat).mySeat })
    Box(Modifier.fillMaxSize()) {
        if (room != null && table != null) {
            turn.Layers { seat ->
                Table(room, table.seenFrom(seat), finale == null && state.pending == null && state.connection == Connection.ONLINE,
                    hints = options.isEmpty(), play)
            }
            if (options.isNotEmpty()) {
                WatchBar(room, options, watching, Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 92.dp)) { watching = it }
            }
        }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().drawBehind {
                if (table == null) drawRect(Color(0xb3041512), Offset(-edges.left, -edges.top),
                    Size(size.width + edges.left + edges.right, size.height + edges.top))
            }.padding(horizontal = 16.dp).height(44.dp),
                verticalAlignment = Alignment.CenterVertically) {
                TileFace(Tile.ZHONG, 19.dp)
                Spacer(Modifier.width(9.dp))
                if (table == null) Label(when {
                    archive?.roomId != null -> "战绩详情"
                    archive != null -> "我的战绩"
                    roundHistory -> "本场战绩"
                    finished -> "总排名"
                    settling -> "本局结算"
                    state.roomId != null -> "房间"
                    else -> stringResource(R.string.app_name)
                }, 18, Gold, true)
                if (table == null) Spacer(Modifier.width(12.dp))
                when {
                    state.roomId != null -> {
                        RoomNumber(state.roomId)
                        if (room != null && table != null) {
                            Label("${table.roundNo}/${room.totalRounds} 局", 13, Mist, modifier = Modifier.padding(start = 6.dp))
                        }
                    }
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
                    // 本人胡牌前不能看战绩，避免得知已胡玩家的牌型。
                    else if (!settling && room.round?.scoresHidden == false) Link("战绩") { roundHistory = true }
                    if (!finished && room.status != RoomStatus.WAITING) {
                        Link(if (room.dissolve == null && room.extend == null) "投票" else "投票中", Gold) { vote = true }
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
                ConnectionLabel(state, table != null)
                Link("设置") { settings = SettingsPage.GENERAL }
            }
            when {
                archive != null -> HistoryPage(archive, requireNotNull(state.player).id, showHistory)
                state.roomId == null -> Lobby(state.lobby, send)
                room == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { Label("正在恢复房间…") }
                roundHistory || settling -> Settlement(room, roundHistory, send)
                room.status == RoomStatus.WAITING -> Waiting(room, send)
            }
        }
        TableEffects(state.events, turn) { seat -> room?.name(seat).orEmpty() }
        if (finale != null) {
            Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { played = finale.id })
        }
    }
    settings?.let {
        Settings(state, it, logout, { page -> settings = page },
            setMusicEnabled, setSoundEnabled, setVoiceEnabled, setVoice, setVibrationEnabled, update.step, checkUpdate)
    }
    if (vote && room != null && !finished) Vote(room, send) { vote = false }
}

/** 牌桌多久没有变化就不再保持亮屏，以免牌局中途搁置后一直亮着。 */
internal const val SCREEN_ON_MILLIS = 5 * 60_000L

/** 等别人出牌时不会触摸屏幕，锁屏后既听不到提示，也可能断线，因此保持亮屏。 */
@Composable
private fun KeepScreenOn(version: Long) {
    val view = LocalView.current
    LaunchedEffect(version) {
        view.keepScreenOn = true
        delay(SCREEN_ON_MILLIS)
        view.keepScreenOn = false
    }
    DisposableEffect(view) { onDispose { view.keepScreenOn = false } }
}

@Composable
fun ConnectionLabel(state: ClientState, compact: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val online = state.connection == Connection.ONLINE
        Box(Modifier.size(7.dp).background(if (online) Mint else Gold, CircleShape))
        val latency = if (online && state.latency != null) "  ${state.latency} ms" else ""
        Label(if (compact && latency.isNotEmpty()) latency.trim() else state.connection.label + latency, 12, Mist)
    }
}

/** 解散投票优先展示，未决的延长投票随后。 */
private fun RoomView.votes(): List<Boolean?>? = dissolve?.votes ?: extend?.votes

private fun RoomView.awaitsMyVote() = votes()?.let { votes -> mySeat?.let { votes[it] } == null } == true

@Composable
private fun Vote(room: RoomView, send: (ClientMsg) -> Unit, close: () -> Unit) {
    val cast = { msg: ClientMsg ->
        send(msg)
        close()
    }
    val dissolve = room.dissolve
    val extend = room.extend
    Dialog(close) {
        Column(Modifier.background(Dark, Corners).panel().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when {
                dissolve != null -> Ballot(room, "${room.name(dissolve.requestedBy)} 申请解散", dissolve.votes, close) {
                    cast(ClientMsg.VoteDissolve(it))
                }
                extend != null -> Ballot(room, "${room.name(extend.requestedBy)} 申请延长 ${extend.rounds} 局", extend.votes, close) {
                    cast(ClientMsg.VoteExtend(extend.rounds, it))
                }
                else -> {
                    Label("发起投票", 19, Gold, true)
                    Label("共 ${room.totalRounds} 局，在线玩家全部同意后生效", 13, Paper)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        EXTEND_OPTIONS.forEach { rounds ->
                            Pill("延长 $rounds 局", fill = Jade, ink = Paper) { cast(ClientMsg.VoteExtend(rounds, true)) }
                        }
                        Pill("解散房间", fill = Red, ink = Paper) { cast(ClientMsg.VoteDissolve(true)) }
                    }
                    Link("关闭", Paper, close)
                }
            }
        }
    }
}

@Composable
private fun Ballot(room: RoomView, title: String, votes: List<Boolean?>, close: () -> Unit, answer: (Boolean) -> Unit) {
    Label(title, 19, Gold, true)
    votes.forEachIndexed { seat, vote ->
        val status = when {
            vote == true -> "同意"
            vote == false -> "反对"
            room.seats[seat]?.player?.isBot == true -> "无需表态"
            room.seats[seat]?.online == true -> "待表态"
            else -> "离线"
        }
        Label("${room.name(seat)}   $status", color = Paper)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Link("关闭", Paper, close)
        val voted = room.mySeat?.let { votes[it] } != null
        Pill(if (voted) "撤销投票" else "反对", fill = Red, ink = Paper) { answer(false) }
        if (!voted) Pill("同意", fill = Jade, ink = Paper) { answer(true) }
    }
}
