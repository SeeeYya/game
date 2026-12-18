package mj.android.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import mj.android.net.MatchHistory
import mj.shared.MatchSummary
import mj.shared.RoomStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val matchTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

internal fun MatchSummary.dateLabel(): String =
    matchTime.format(Instant.ofEpochMilli(startedAt).atZone(ZoneId.systemDefault()))

internal fun MatchSummary.statusLabel() = when {
    dissolved -> "已解散"
    status == RoomStatus.FINISHED -> "已打满"
    status == RoomStatus.BETWEEN_ROUNDS -> "局间休息"
    else -> "进行中"
}

@Composable
internal fun HistoryPage(history: MatchHistory, playerId: String, load: (String?) -> Unit) {
    // 查看详情后返回，保留原来的滚动位置。
    val listState = rememberLazyListState()
    val matches = history.matches
    val detail = history.detail
    when {
        history.error != null -> Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            Label(history.error, 16, lines = 3)
            Spacer(Modifier.height(12.dp))
            Pill("重新加载") { load(history.roomId) }
        }
        detail != null -> {
            val summary = detail.summary
            Scoreboard(summary.players, summary.totals, detail.rounds, summary.status == RoomStatus.FINISHED)
        }
        matches == null || history.roomId != null ->
            Box(Modifier.fillMaxSize(), Alignment.Center) { Label("战绩加载中…") }
        matches.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) { Label("暂无战绩", 18) }
        else -> LazyColumn(
            state = listState,
            contentPadding = PaddingValues(horizontal = 21.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(matches, key = { it.roomId }) { match ->
                MatchRow(match, playerId) { load(match.roomId) }
            }
        }
    }
}

@Composable
private fun MatchRow(match: MatchSummary, playerId: String, open: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().panel().clickable(onClickLabel = "查看战绩", onClick = open).padding(15.dp, 11.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(164.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(match.roomId, 18, bold = true)
                Spacer(Modifier.width(10.dp))
                Label(match.statusLabel(), 13, if (match.dissolved) Gold else Mint)
            }
            Label(match.dateLabel(), 13, Mist)
            Label("${match.roundsPlayed} / ${match.totalRounds} 局", 13, Mist)
        }
        match.players.forEachIndexed { seat, player ->
            val me = player.id == playerId
            val score = match.totals[seat]
            val scoreColor = when {
                score > 0 -> Mint
                score < 0 -> Color(0xffff9c87)
                else -> Mist
            }
            val shape = RoundedCornerShape(9.dp)
            Row(
                Modifier.weight(1f).heightIn(min = 64.dp)
                    .background(if (me) Gold.copy(.10f) else Color.White.copy(.05f), shape)
                    .then(if (me) Modifier.border(1.dp, Gold, shape) else Modifier)
                    .padding(9.dp, 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Avatar(player.avatar, 30.dp)
                Column {
                    Label(player.nickname, 13, if (me) Gold else Paper, bold = me, lines = 3)
                    Label(score.signed(), 18, scoreColor, true)
                }
            }
        }
        Label("›", 24, Gold)
    }
}
