package mj.android

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import kotlinx.coroutines.flow.StateFlow
import mj.android.TableSound.*
import mj.android.data.Voice
import mj.android.net.ClientState
import mj.android.net.Connection
import mj.rules.api.Action
import mj.rules.api.RoundEvent

internal data class SoundBatch(val roomId: String, val seen: Long, val sounds: List<TableSound>)

/** 进入房间、重连或重新打开声音时以当前队列为基线。无声事件也推进已播位置。 */
internal fun ClientState.soundBatch(previous: SoundBatch?): SoundBatch? {
    val id = room?.roomId ?: return null
    if ((!soundEnabled && !voiceEnabled) || connection != Connection.ONLINE || resync) return null
    val latest = events.lastOrNull()?.id ?: 0
    if (previous?.roomId != id) return SoundBatch(id, latest, emptyList())

    val discard = events.indexOfLast { it.event is RoundEvent.Discarded }
    val sounds = buildList {
        for ((index, item) in events.withIndex()) {
            if (item.id <= previous.seen) continue
            when (val event = item.event) {
                is RoundEvent.Drew -> if (soundEnabled && event.seat == item.mySeat) add(DRAW)
                is RoundEvent.Discarded -> if (index == discard) {
                    if (soundEnabled) add(DISCARD)
                    if (voiceEnabled) add(TableSound.report(event.tile))
                }
                is RoundEvent.Melded -> if (voiceEnabled) {
                    add(if (event.meld.kind.isGang) CALL_GANG else CALL_PENG)
                }
                is RoundEvent.Won -> if (voiceEnabled) {
                    add(if (event.wins.all { it.fromSeat == null }) CALL_ZIMO else CALL_HU)
                }
                else -> Unit
            }
        }
    }
    return SoundBatch(id, latest, sounds)
}

/** legal 已按本人座位裁剪。恢复时的第一份快照、同一决策的后续更新都不震。 */
internal fun ClientState.shouldVibrate(previous: ClientState?): Boolean {
    if (!vibrationEnabled || connection != Connection.ONLINE || resync) return false
    if (previous?.connection != Connection.ONLINE || previous.resync || previous.connectionId != connectionId) return false
    val round = room?.round ?: return false
    if (previous.room?.roomId != room.roomId) return false
    val before = previous.room.round
    if (before?.roundNo == round.roundNo && before.decisionId == round.decisionId) return false
    return round.legal.any { it == Action.Peng || it is Action.Gang || it == Action.Hu }
}

internal suspend fun playTableSounds(context: Context, states: StateFlow<ClientState>) {
    val vibrator = runCatching { context.getSystemService(Vibrator::class.java) }.getOrNull()
    var last: ClientState? = null
    var previous: SoundBatch? = null
    var player: TablePlayer? = null
    try {
        states.collect { state ->
            val before = last
            if (state.shouldVibrate(before)) runCatching {
                if (vibrator?.hasVibrator() == true) {
                    vibrator.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
                }
            }
            val reconnected = before?.connectionId != state.connectionId
            val batch = state.soundBatch(if (reconnected) null else previous)
            if (reconnected || batch?.roomId != previous?.roomId || before?.voice != state.voice ||
                before.soundEnabled != state.soundEnabled || before.voiceEnabled != state.voiceEnabled) {
                player?.close()
                player = batch?.let { TablePlayer(context, state.voice) }
            }
            if (batch != null) player?.play(batch.sounds)
            previous = batch
            last = state
        }
    } finally {
        player?.close()
        runCatching { vibrator?.cancel() }
    }
}

private const val SPACING_MILLIS = 80L
// 两套录音共用间隔，按较长一套的发声段留余量，略过男声报牌末尾的静音。
private const val REPORT_MILLIS = 850L
private const val CALL_MILLIS = 550L
private const val ZIMO_MILLIS = 900L

/** 新弃牌替换待播的落牌声和报牌。为报牌和喊牌留出读完的时间，摸牌声不占用语音队列。 */
internal class SoundTiming {
    private var afterDiscard = 0L
    private var afterShout = 0L

    // 按目标发声时间排队，播放时再扣除录音开头的静音。
    fun schedule(sound: TableSound, now: Long): Long {
        val target = now + sound.kind.delayMillis
        return when (sound.kind) {
            SoundKind.DRAW -> target
            SoundKind.LANDING -> maxOf(target, afterShout).also { afterDiscard = it + SPACING_MILLIS }
            SoundKind.REPORT -> maxOf(target, afterShout + SPACING_MILLIS).also { afterDiscard = it + REPORT_MILLIS }
            SoundKind.CALL -> {
                val at = maxOf(target, afterDiscard, afterShout)
                afterShout = at + if (sound == CALL_ZIMO) ZIMO_MILLIS else CALL_MILLIS
                at
            }
        }
    }
}

private class TablePlayer(context: Context, voice: Voice) {
    private val thread = HandlerThread("TableSounds").apply { start() }
    private val handler = Handler(thread.looper)
    private var pool: SoundPool? = null
    private val samples = mutableMapOf<TableSound, Int>()
    private val loaded = mutableSetOf<Int>()
    private val timing = SoundTiming()
    private val discard = Any()
    private var landingStream = 0
    private var landingAt = 0L

    init {
        handler.post { runCatching { preload(context, voice) } }
    }

    private fun preload(context: Context, voice: Voice) {
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        val audio = SoundPool.Builder().setMaxStreams(4).setAudioAttributes(attributes).build()
        pool = audio
        audio.setOnLoadCompleteListener { _, sample, status ->
            if (status == 0) loaded += sample
        }
        for (sound in TableSound.entries) {
            runCatching { samples[sound] = audio.load(context, sound.resource(voice), 1) }
        }
    }

    fun play(sounds: List<TableSound>) {
        val now = SystemClock.uptimeMillis()
        if (sounds.any { it.isDiscard }) {
            handler.removeCallbacksAndMessages(discard)
            // 落牌录音可能已开始播放，但还在开头的静音段。
            handler.post {
                if (SystemClock.uptimeMillis() < landingAt) runCatching { pool?.stop(landingStream) }
            }
        }
        for (sound in sounds) {
            val target = timing.schedule(sound, now)
            val token = if (sound.isDiscard) discard else null
            handler.postAtTime({ playSample(sound) }, token, sound.kind.startAt(now, target))
        }
    }

    private fun playSample(sound: TableSound) {
        val sample = samples[sound] ?: return
        if (sample in loaded) runCatching {
            val stream = pool?.play(sample, 1f, 1f, 1, 0, 1f) ?: return
            if (sound == DISCARD && stream != 0) {
                landingStream = stream
                landingAt = SystemClock.uptimeMillis() + sound.kind.leadingSilenceMillis
            }
        }
    }

    fun close() {
        handler.removeCallbacksAndMessages(null)
        handler.post { runCatching { pool?.release() } }
        thread.quitSafely()
    }
}
