package mj.rules.game

import mj.rules.api.HandEvaluator
import mj.rules.api.Round
import mj.rules.api.RoundFactory
import mj.rules.api.RoundSetup
import mj.rules.api.Tile

/** 邻水麻将单局状态机。任务卡 T2 实现。 */
class LinshuiRounds(private val evaluator: HandEvaluator) : RoundFactory {
    override fun start(setup: RoundSetup): Round = TODO("T2")

    override fun restore(snapshot: String): Round = TODO("T2")

    override fun shuffledWall(seed: Long): List<Tile> = TODO("T2")
}
