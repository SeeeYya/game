package mj.android.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import mj.android.ui.tiles.TileFace
import mj.rules.api.*
import mj.shared.*

@Composable
fun Settlement(room: RoomView, historyOnly: Boolean, send: (ClientMsg) -> Unit) {
    val finished = room.status == RoomStatus.FINISHED
    val match = room.match
    val players = match?.players ?: room.seats.map { it?.player }
    val totals = match?.totals ?: room.seats.mapIndexed { seat, value ->
        value?.total ?: room.history.sumOf { it.net[seat] }
    }
    Scoreboard(players, totals, room.history, finished, room.round) {
        if (finished) {
            Pill("返回大厅", Modifier.fillMaxWidth(), Jade, Paper) { send(ClientMsg.LeaveRoom) }
        } else if (!historyOnly && room.roundNo == room.totalRounds) {
            // 最后一局已打完，服务端等延长投票有结果后再续局或结束。
            Pill("等待延长投票结果", Modifier.fillMaxWidth(), Jade, Paper, enabled = false) {}
        } else if (!historyOnly) {
            val ready = room.mySeat?.let { room.seats[it]?.ready } == true
            val count = room.seats.count { it?.ready == true }
            Pill(if (ready) "取消准备   $count/4" else "准备下一局   $count/4", Modifier.fillMaxWidth(), Jade, Paper) {
                send(ClientMsg.SetReady(!ready))
            }
        }
    }
}

@Composable
internal fun Scoreboard(
    players: List<PlayerInfo?>,
    finalTotals: List<Int>,
    history: List<RoundResult>,
    finished: Boolean,
    live: RoundView? = null,
    footer: @Composable () -> Unit = {},
) {
    fun name(seat: Int) = players[seat]?.nickname ?: "${seat + 1} 号位"
    val rounds = history.map { it.roundNo } + listOfNotNull(live?.roundNo)
    // 牌局进行中打开时先看上一局，方便复盘。
    var selected by remember(rounds.lastOrNull()) {
        mutableIntStateOf(history.lastOrNull()?.roundNo ?: live?.roundNo ?: 0)
    }
    val result = history.firstOrNull { it.roundNo == selected }
    val wins = result?.wins ?: live?.seats?.mapNotNull { it.won }?.sortedBy { it.order }.orEmpty()
    val payments = result?.payments ?: live?.payments.orEmpty()
    val totals = if (finished) finalTotals else finalTotals.mapIndexed { seat, total ->
        total - history.filter { it.roundNo > selected }.sumOf { it.net[seat] }
    }
    Row(Modifier.fillMaxSize().padding(21.dp, 15.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.width(236.dp).fillMaxHeight().background(Paper, Corners).padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val title = when {
                    finished -> "总排名"
                    rounds.isEmpty() -> "本场积分"
                    else -> "第 $selected 局"
                }
                Label(title, 19, Ink, true, Modifier.weight(1f))
                Label("累计", 13, Ink, modifier = Modifier.width(44.dp))
            }
            val order = if (finished) totals.indices.sortedByDescending { totals[it] } else totals.indices.toList()
            order.forEach { seat ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (finished) Label("${1 + totals.count { it > totals[seat] }}", 14, Red, true, Modifier.width(18.dp))
                    Avatar(players[seat]?.avatar ?: seat, 30.dp)
                    Spacer(Modifier.width(7.dp))
                    Label(name(seat), 14, Ink, true, Modifier.weight(1f))
                    Label(totals[seat].signed(), 16, Ink, true, Modifier.width(44.dp))
                }
            }
            if (result != null) Label("下局庄家   ${name(result.nextDealer)}", 14, Ink)
            footer()
        }
        Column(Modifier.weight(1f).fillMaxHeight().panel().padding(16.dp, 12.dp)) {
            if (rounds.isEmpty()) {
                Box(Modifier.fillMaxSize(), Alignment.Center) { Label("暂无已结算的牌局", color = Mist) }
                return@Column
            }
            val scroll = rememberScrollState()
            LaunchedEffect(rounds.size) { scroll.scrollTo(scroll.maxValue) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    rounds.forEach { number ->
                        val active = selected == number
                        Pill("第 $number 局", fill = if (active) Gold else Line, ink = if (active) Dark else Paper) {
                            selected = number
                        }
                    }
                }
                // 四家手牌占满一屏，提示下方还有内容。
                if (result != null && result.hands.isNotEmpty()) {
                    Label("上滑看计番与收付", 12, Mist, modifier = Modifier.padding(start = 10.dp))
                }
            }
            Spacer(Modifier.height(10.dp))
            key(selected) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (result != null && result.hands.isEmpty()) Label("这一局没有保存手牌", 13, Mist)
                    result?.hands?.forEachIndexed { seat, hand ->
                        val win = result.wins.find { it.seat == seat }
                        val ting = result.chaJiao.find { it.seat == seat }
                        val outcome = when {
                            win != null -> "${win.source(::name)}   ${win.score.pattern}   ${win.score.total} 番"
                            ting == null -> "未胡"
                            else -> ting.tile?.let { "下叫   ${it.label}最高 ${ting.fan} 番" } ?: "未下叫"
                        }
                        FinalHandRow(name(seat), hand, win?.tile, outcome)
                    }
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        Column(Modifier.weight(1.1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (wins.isEmpty()) Label(if (live != null && result == null) "暂无胡牌" else "本局无人胡牌", color = Mist)
                            wins.forEach { win ->
                                Label("${name(win.seat)}   ${win.tile.label} · ${win.source(::name)}   ${win.score.pattern}   ${win.score.total} 番",
                                    16, Gold, true, lines = 4)
                                ScoreDetails(win.score)
                            }
                            if (result != null) {
                                Label("查叫", 15, Gold, true)
                                if (result.chaJiao.isEmpty()) Label("本局无查叫", 13, Mist)
                                result.chaJiao.forEach { record ->
                                    val detail = record.tile?.let { "${it.label}   ${record.score?.pattern.orEmpty()}   ${record.fan} 番" } ?: "未下叫"
                                    Label("${name(record.seat)}   $detail", lines = 3)
                                    record.score?.let { ScoreDetails(it) }
                                }
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Label("收付明细", 15, Gold, true)
                            if (payments.isEmpty()) Label("暂无收付", 13, Mist)
                            payments.forEach { payment ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Label("${name(payment.from)}  →  ${name(payment.to)}", lines = 4)
                                        Label(payment.reason, 12, Mist, lines = 3)
                                    }
                                    Label("${payment.amount} 分", 15, Gold, true)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun WinRecord.source(name: (Int) -> String): String {
    val from = fromSeat ?: return "自摸"
    val robbed = score.items.any { it.name == WinEvent.QIANG_GANG.label }
    return "${name(from)} ${if (robbed) "被抢杠" else "放炮"}"
}

@Composable
private fun ScoreDetails(score: HandScore) {
    score.items.forEach {
        Label("${it.name}   ${it.fan.signed()} 番    ${it.detail}", 13, Mist, lines = 4)
    }
}

/** 复盘用的一家手牌：牌组、手牌、胡张依次排开，胡张描边。 */
@Composable
private fun FinalHandRow(name: String, hand: FinalHand, win: Tile?, outcome: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Label(name, 13, Paper, true)
            Label("缺${hand.missingSuit.label}", 12, Mist)
            Label(outcome, 13, if (win != null) Gold else Mist, win != null, Modifier.weight(1f))
        }
        val groups = hand.melds.map { it.faces(null) } + listOf(hand.tiles, listOfNotNull(win)).filter { it.isNotEmpty() }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width = with(LocalDensity.current) {
                val gaps = (groups.size - 1) * 6.dp.roundToPx()
                minOf(26.dp, ((constraints.maxWidth - gaps) / groups.sumOf { it.size }).toDp())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                groups.forEachIndexed { index, tiles ->
                    Row {
                        tiles.forEach { TileFace(it, width, highlighted = win != null && index == groups.lastIndex) }
                    }
                }
            }
        }
    }
}
