package mj.android.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
    var selected by remember(rounds.lastOrNull()) { mutableIntStateOf(rounds.lastOrNull() ?: 0) }
    val result = history.firstOrNull { it.roundNo == selected }
    val wins = result?.wins ?: live?.seats?.mapNotNull { it.won }?.sortedBy { it.order }.orEmpty()
    val payments = result?.payments ?: live?.payments.orEmpty()
    val totals = if (finished) finalTotals else finalTotals.mapIndexed { seat, total ->
        total - history.filter { it.roundNo > selected }.sumOf { it.net[seat] }
    }
    Row(Modifier.fillMaxSize().padding(21.dp, 15.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.width(292.dp).fillMaxHeight().background(Paper, Corners).padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val title = when {
                    finished -> "总排名"
                    rounds.isEmpty() -> "本场积分"
                    else -> "第 $selected 局"
                }
                Label(title, 19, Ink, true, Modifier.weight(1f))
                if (rounds.isNotEmpty()) Label("本局", 13, Ink, modifier = Modifier.width(60.dp))
                Label("累计", 13, Ink, modifier = Modifier.width(44.dp))
            }
            val order = if (finished) totals.indices.sortedByDescending { totals[it] } else totals.indices.toList()
            order.forEach { seat ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (finished) Label("${1 + totals.count { it > totals[seat] }}", 14, Red, true, Modifier.width(18.dp))
                    Avatar(players[seat]?.avatar ?: seat, 30.dp)
                    Spacer(Modifier.width(7.dp))
                    Label(name(seat), 14, Ink, true, Modifier.weight(1f))
                    val score = result?.net?.get(seat)
                        ?: (payments.sumOf { if (it.to == seat) it.amount else 0 } -
                            payments.sumOf { if (it.from == seat) it.amount else 0 })
                    if (rounds.isNotEmpty()) Label(score.signed(), 16, if (score < 0) Red else Jade, true, Modifier.width(60.dp))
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
            Row(Modifier.horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rounds.forEach { number ->
                    val active = selected == number
                    Pill("第 $number 局", fill = if (active) Gold else Line, ink = if (active) Dark else Paper) {
                        selected = number
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            key(selected) {
                Row(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Column(Modifier.weight(1.1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (wins.isEmpty()) Label(if (live != null && result == null) "暂无胡牌" else "本局无人胡牌", color = Mist)
                        wins.forEach { win ->
                            val from = win.fromSeat
                            val source = when {
                                from == null -> "自摸"
                                win.score.items.any { it.name == WinEvent.QIANG_GANG.label } -> "${name(from)} 被抢杠"
                                else -> "${name(from)} 放炮"
                            }
                            Label("${name(win.seat)}   ${win.tile.label} · $source   ${win.score.pattern}   ${win.score.total} 番",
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

@Composable
private fun ScoreDetails(score: HandScore) {
    score.items.forEach {
        Label("${it.name}   ${it.fan.signed()} 番    ${it.detail}", 13, Mist, lines = 4)
    }
}
