package mj.rules.scoring

import mj.rules.api.HandEvaluator
import mj.rules.api.HandInput
import mj.rules.api.HandScore
import mj.rules.api.Meld
import mj.rules.api.Suit
import mj.rules.api.TingResult

/** 邻水麻将判胡与计番。任务卡 T1 实现。 */
object LinshuiScoring : HandEvaluator {
    override fun evaluate(input: HandInput): HandScore? = TODO("T1")

    override fun bestTing(concealed: IntArray, melds: List<Meld>, missingSuit: Suit): TingResult? = TODO("T1")
}
