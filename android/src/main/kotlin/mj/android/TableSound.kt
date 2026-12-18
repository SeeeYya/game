package mj.android

import mj.android.data.Voice
import mj.rules.api.Tile

internal enum class SoundKind(val delayMillis: Long, val leadingSilenceMillis: Long = 0) {
    // 两段牌声按解码后首次达到 −40 dBFS 的时间补偿。摸牌最早只能在收到事件时播放。
    LANDING(320, 229), DRAW(0, 182), CALL(260), REPORT(400);

    fun startAt(now: Long, target: Long) = maxOf(now, target - leadingSilenceMillis)
}

internal enum class TableSound(val kind: SoundKind, private val female: Int, private val male: Int = female) {
    DISCARD(SoundKind.LANDING, R.raw.sfx_discard),
    DRAW(SoundKind.DRAW, R.raw.sfx_draw),

    CALL_PENG(SoundKind.CALL, R.raw.call_f_peng, R.raw.call_m_peng),
    CALL_GANG(SoundKind.CALL, R.raw.call_f_gang, R.raw.call_m_gang),
    CALL_ZIMO(SoundKind.CALL, R.raw.call_f_zimo, R.raw.call_m_zimo),
    CALL_HU(SoundKind.CALL, R.raw.call_f_hu, R.raw.call_m_hu),

    // 按 Tile.id 排列。资源名保留上游编号，便于对照原录音。
    // majiang0@97adf1a Assets/Scripts/Unity/CGamePanel.cs:941 和 CUIHelper.cs:76–78
    // 用相同的花色、点数加载 mjt 和 handmah，牌图 1 筒、2 万、3 条、45/46/47 中发白。
    // beimi@5773bf2 cards/DeskCards.js:36–47 只说明牌面，lib/Audio.js:48–63 只拼路径。
    // 未找到选取录音的代码。按尾音频谱推断 1–9 条（幺鸡）、11–19 万、21–29 筒，
    // 31–61 同为风牌，71/81/91 按字牌次序及声韵推断为中发白。
    WAN1(SoundKind.REPORT, R.raw.voice_f_11, R.raw.voice_m_2_1),
    WAN2(SoundKind.REPORT, R.raw.voice_f_12, R.raw.voice_m_2_2),
    WAN3(SoundKind.REPORT, R.raw.voice_f_13, R.raw.voice_m_2_3),
    WAN4(SoundKind.REPORT, R.raw.voice_f_14, R.raw.voice_m_2_4),
    WAN5(SoundKind.REPORT, R.raw.voice_f_15, R.raw.voice_m_2_5),
    WAN6(SoundKind.REPORT, R.raw.voice_f_16, R.raw.voice_m_2_6),
    WAN7(SoundKind.REPORT, R.raw.voice_f_17, R.raw.voice_m_2_7),
    WAN8(SoundKind.REPORT, R.raw.voice_f_18, R.raw.voice_m_2_8),
    WAN9(SoundKind.REPORT, R.raw.voice_f_19, R.raw.voice_m_2_9),
    TIAO1(SoundKind.REPORT, R.raw.voice_f_1, R.raw.voice_m_3_1),
    TIAO2(SoundKind.REPORT, R.raw.voice_f_2, R.raw.voice_m_3_2),
    TIAO3(SoundKind.REPORT, R.raw.voice_f_3, R.raw.voice_m_3_3),
    TIAO4(SoundKind.REPORT, R.raw.voice_f_4, R.raw.voice_m_3_4),
    TIAO5(SoundKind.REPORT, R.raw.voice_f_5, R.raw.voice_m_3_5),
    TIAO6(SoundKind.REPORT, R.raw.voice_f_6, R.raw.voice_m_3_6),
    TIAO7(SoundKind.REPORT, R.raw.voice_f_7, R.raw.voice_m_3_7),
    TIAO8(SoundKind.REPORT, R.raw.voice_f_8, R.raw.voice_m_3_8),
    TIAO9(SoundKind.REPORT, R.raw.voice_f_9, R.raw.voice_m_3_9),
    TONG1(SoundKind.REPORT, R.raw.voice_f_21, R.raw.voice_m_1_1),
    TONG2(SoundKind.REPORT, R.raw.voice_f_22, R.raw.voice_m_1_2),
    TONG3(SoundKind.REPORT, R.raw.voice_f_23, R.raw.voice_m_1_3),
    TONG4(SoundKind.REPORT, R.raw.voice_f_24, R.raw.voice_m_1_4),
    TONG5(SoundKind.REPORT, R.raw.voice_f_25, R.raw.voice_m_1_5),
    TONG6(SoundKind.REPORT, R.raw.voice_f_26, R.raw.voice_m_1_6),
    TONG7(SoundKind.REPORT, R.raw.voice_f_27, R.raw.voice_m_1_7),
    TONG8(SoundKind.REPORT, R.raw.voice_f_28, R.raw.voice_m_1_8),
    TONG9(SoundKind.REPORT, R.raw.voice_f_29, R.raw.voice_m_1_9),
    ZHONG(SoundKind.REPORT, R.raw.voice_f_71, R.raw.voice_m_4_5),
    FA(SoundKind.REPORT, R.raw.voice_f_81, R.raw.voice_m_4_6),
    BAI(SoundKind.REPORT, R.raw.voice_f_91, R.raw.voice_m_4_7);

    val isDiscard: Boolean get() = kind == SoundKind.LANDING || kind == SoundKind.REPORT

    fun resource(voice: Voice) = if (voice == Voice.FEMALE) female else male

    companion object {
        private val reports = entries.filter { it.kind == SoundKind.REPORT }
        fun report(tile: Tile) = reports[tile.id]
    }
}
