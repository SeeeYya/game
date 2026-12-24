package mj.android

import java.time.LocalDateTime
import java.time.ZoneId
import mj.android.net.ClientState
import mj.android.net.Connection
import mj.rules.api.*
import mj.shared.*

internal object Fixtures {
    val players = listOf("小川", "竹林听雨", "老周", "南风").mapIndexed { i, name ->
        PlayerInfo("player$i", name, listOf(0, 6, 2, 1)[i])
    }
    val lobby = LobbyView(12, listOf(
        RoomSummary("638521", RoomStatus.WAITING, listOf(players[1], null, players[2], null), 0, 8),
        RoomSummary("109846", RoomStatus.PLAYING, players, 3, 4),
        RoomSummary("276015", RoomStatus.WAITING, listOf(null, players[3], null, null), 0, 16),
    ))
    val state = ClientState("https://mj.example.com", Connection.ONLINE, players[0], 28, lobby)
    val room = RoomView("638521", 17, RoomStatus.WAITING, 8, 0,
        players.mapIndexed { i, p -> RoomSeat(p, i != 0, true, 0) }, 0, null, emptyList(), null)
    val waiting = room.copy(seats = room.seats.take(3) + null)

    private fun tile(code: String) = Tiles.parse(code).single()
    val win = WinRecord(1, tile("9w"), 2, HandScore("清七对",
        listOf(ScoreItem("七对", 9, "七组对子"), ScoreItem("清一色", 5, "全万"),
            ScoreItem("多缺一门", 1)), 15), 1)
    val result = RoundResult(1, listOf(win),
        listOf(ChaJiaoRecord(0, 8, tile("3p"), HandScore("清一色", listOf(ScoreItem("清一色", 8)), 8)),
            ChaJiaoRecord(2, 0, null, null), ChaJiaoRecord(3, 0, null, null)),
        listOf(Payment(2, 1, 15, "点炮"), Payment(2, 0, 8, "查叫补差"), Payment(3, 0, 8, "查叫补差")),
        listOf(16, 15, -23, -8), 1,
        listOf(
            FinalHand(Tiles.parse("1245678999p"), listOf(Meld(MeldKind.PENG, tile("5p"), 2)), Suit.WAN),
            FinalHand(Tiles.parse("1122334455669w"), emptyList(), Suit.TIAO),
            FinalHand(Tiles.parse("1369s 2479p 11223z"), emptyList(), Suit.WAN),
            FinalHand(Tiles.parse("788w 1248s 133z"), listOf(Meld(MeldKind.AN_GANG, tile("7s"))), Suit.TONG),
        ))
    val settlement = room.copy(
        roundNo = 2, status = RoomStatus.BETWEEN_ROUNDS,
        seats = room.seats.mapIndexed { i, s -> s?.copy(total = result.net[i] * 2, ready = false) },
        history = listOf(result, result.copy(roundNo = 2)),
    )

    private val startTime = LocalDateTime.of(2026, 12, 16, 20, 15)
        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val completed = MatchSummary(
        room.roomId, startTime, startTime + 3_600_000, RoomStatus.FINISHED, false,
        4, 4, players, result.net.map { it * 4 },
    )
    val detail = MatchDetail(completed, (1..4).map { result.copy(roundNo = it) })
    val matches = listOf(
        completed,
        completed.copy(roomId = "823476", startedAt = startTime - 88_200_000, endedAt = startTime - 86_400_000,
            dissolved = true, totalRounds = 8, roundsPlayed = 2,
            players = players.reversed(), totals = listOf(18, -9, 3, -12)),
        completed.copy(roomId = "160285", startedAt = startTime - 171_000_000, endedAt = startTime - 168_000_000,
            totalRounds = 8, roundsPlayed = 8, totals = listOf(-23, 0, 55, -32)),
    )

    val dingQue = RoundView(1, 0, 0, Phase.DING_QUE, 1, 67, 0,
        Tiles.parse("12347w 236s 459p 123z"), null,
        players.indices.map { SeatView(it, if (it == 0) 14 else 13, emptyList(), emptyList(), null, it == 1, null) },
        null, null, Suit.NUMBERED.map { Action.DingQue(it) }, listOf(0, 2, 3), false, emptyList(), null)

    /** 本人已选定缺条，等待其他玩家。 */
    val dingQueChosen = dingQue.copy(
        seats = dingQue.seats.map { if (it.seat == 0) it.copy(missingSuit = Suit.TIAO, dingQueChosen = true) else it },
        legal = emptyList(), waitingFor = listOf(2, 3),
    )

    val actions = dingQue.copy(
        phase = Phase.PLAYING, decisionId = 24, wallRemaining = 38, currentSeat = 3,
        myHand = Tiles.parse("11123w 456s 22z"),
        seats = listOf(
            SeatView(0, 10, listOf(Meld(MeldKind.PENG, tile("3z"), 1)),
                Tiles.parse("134578p 9w"), Suit.TONG, true, null),
            SeatView(1, 10, listOf(Meld(MeldKind.AN_GANG, tile("3p"))),
                Tiles.parse("1569s 28w 2z"), Suit.TIAO, true, null),
            SeatView(2, 10, listOf(Meld(MeldKind.MING_GANG, tile("4p"), 0)),
                Tiles.parse("24578w 1s"), Suit.WAN, true, null),
            SeatView(3, 10, listOf(Meld(MeldKind.BU_GANG, tile("7s"), 0)),
                Tiles.parse("598p 2s 91w"), Suit.TONG, true, null),
        ),
        lastDiscard = tile("1w"), lastDiscardSeat = 3,
        legal = listOf(Action.Pass, Action.Peng, Action.Gang(tile("1w")), Action.Hu),
        // 响应窗口：出牌者仍是 currentSeat，waitingFor 对所有人都列出其余三家。
        waitingFor = listOf(0, 1, 2),
    )
    /** 同一响应窗口中本人无操作（或已表态）时的视图。 */
    val responding = actions.copy(legal = emptyList())
    val drawn = actions.copy(currentSeat = 0, waitingFor = listOf(0), myHand = Tiles.parse("123w 456s 68p 123z"), myDrawn = tile("6p"),
        legal = Tiles.parse("68p").map { Action.Discard(it) }, lastDiscard = null, lastDiscardSeat = null)
    val other = actions.copy(currentSeat = 1, legal = emptyList(), waitingFor = listOf(1))
    val robbing = actions.copy(
        currentSeat = 3, robSeat = 3, robTile = tile("3w"),
        myHand = Tiles.parse("12456w 789s 22z"),
        seats = actions.seats.map { seat ->
            if (seat.seat == 3) seat.copy(handCount = 11, melds = listOf(Meld(MeldKind.PENG, tile("3w"), 1)))
            else seat
        },
        legal = listOf(Action.Pass, Action.Hu),
    )
    /** 本人已胡，可以看战绩。 */
    val watching = other.copy(seats = other.seats.map { if (it.seat == 0) it.copy(won = win.copy(seat = 0)) else it })
    /** 本人已胡，能看到其余三家手牌，轮到下家出牌。 */
    val spectating = watching.copy(seats = watching.seats.map {
        when (it.seat) {
            1 -> it.copy(handCount = 11, hand = Tiles.parse("34566w 5s 67889p"), drawn = tile("8p"))
            2 -> it.copy(hand = Tiles.parse("4578s 1156p 22z"))
            3 -> it.copy(hand = Tiles.parse("22455w 3s 1123z"))
            else -> it
        }
    })
    val melds = actions.copy(
        currentSeat = 0, waitingFor = listOf(0),
        myHand = Tiles.parse("12z"), myDrawn = tile("2z"),
        seats = actions.seats.map { seat ->
            when (seat.seat) {
                0 -> seat.copy(handCount = 2, melds = listOf(
                    Meld(MeldKind.PENG, tile("3z"), 1), Meld(MeldKind.MING_GANG, tile("6w"), 2),
                    Meld(MeldKind.BU_GANG, tile("3s"), 3), Meld(MeldKind.AN_GANG, tile("4s")),
                ))
                1 -> seat.copy(handCount = 1, melds = seat.melds + listOf(
                    Meld(MeldKind.PENG, tile("5w"), 0), Meld(MeldKind.MING_GANG, tile("6p"), 2),
                    Meld(MeldKind.BU_GANG, tile("3w"), 0),
                ))
                else -> seat
            }
        },
        legal = Tiles.parse("12z").map { Action.Discard(it) },
        lastDiscard = null, lastDiscardSeat = null,
    )
    /** 残局：牌河最长、已有人胡牌、对家牌组最多。 */
    val crowded = melds.copy(
        wallRemaining = 3,
        payments = listOf(Payment(2, 1, 115, "点炮"), Payment(3, 1, 20, "自摸")),
        seats = melds.seats.map { seat ->
            seat.copy(
                discards = (seat.discards + Tiles.parse("123456789p 123456789s 123w 12z")).take(if (seat.seat == 0) 26 else 22),
                melds = if (seat.seat == 2) melds.seats[1].melds else seat.melds,
                handCount = if (seat.seat == 2) 1 else seat.handCount,
                won = win.takeIf { seat.seat == 1 || seat.seat == 2 },
            )
        },
        lastDiscard = tile("1p"), lastDiscardSeat = 3,
    )
    private fun won(seat: Int, code: String, from: Int?, order: Int = 1) = win.copy(seat = seat, tile = tile(code), fromSeat = from, order = order)
    private fun RoundView.winning(vararg wins: WinRecord) = copy(
        payments = wins.flatMap { w -> (w.fromSeat?.let(::listOf) ?: (seats.indices - w.seat)).map { Payment(it, w.seat, 15, "") } },
        seats = seats.map { s ->
            val w = wins.find { it.seat == s.seat }
            s.copy(won = w, handCount = if (w != null && w.fromSeat == null) s.handCount + 1 else s.handCount)
        },
    )
    /** 已有人胡牌的牌桌：碰杠与胡张分在两侧、本家胡牌、满手 13 张时的上下边界。 */
    val won = mapOf(
        "sides" to drawn.winning(won(1, "8w", 2), won(3, "3p", null, 2)),
        "self" to other.copy(currentSeat = 3, waitingFor = listOf(3)).winning(won(0, "4w", 1), won(2, "5p", 0, 2)),
        "full" to other.unmelded().winning(won(2, "5s", 1), won(3, "5s", 1)),
        "full-right" to other.copy(currentSeat = 3, waitingFor = listOf(3)).unmelded().winning(won(1, "5p", 2)),
    )
    private fun RoundView.unmelded() = copy(seats = seats.map { if (it.seat == mySeat) it else it.copy(handCount = 13, melds = emptyList()) })
    fun playing(round: RoundView) = room.copy(roundNo = 1, status = RoomStatus.PLAYING, round = round)
}
