package mj.server.room

import mj.rules.api.Action
import mj.rules.api.RoundView
import mj.rules.api.Tile
import kotlin.random.Random

internal object Bot {
    fun choose(view: RoundView): Action {
        val legal = view.legal
        legal.filterIsInstance<Action.DingQue>().minByOrNull { choice ->
            view.myHand.count { it.suit == choice.suit }
        }?.let { return it }
        if (Action.Hu in legal) return Action.Hu
        legal.filterIsInstance<Action.Gang>().firstOrNull()?.let { return it }
        if (Action.Peng in legal && Random.nextBoolean()) return Action.Peng
        val discards = legal.filterIsInstance<Action.Discard>()
        if (discards.isEmpty()) return if (Action.Pass in legal) Action.Pass else legal.random()

        val missing = view.seats[view.mySeat].missingSuit
        fun isolated(tile: Tile) = view.myHand.none {
            it.suit == tile.suit && it != tile && kotlin.math.abs(it.rank - tile.rank) <= 2
        }
        val byPriority = discards.groupBy {
            val tile = it.tile
            val single = view.myHand.count { held -> held == tile } == 1
            when {
                tile.suit == missing -> 0
                single && tile.isHonor -> 1
                single && tile.rank in listOf(1, 9) && isolated(tile) -> 2
                else -> 3
            }
        }
        return byPriority.getValue(byPriority.keys.min()).random()
    }
}
