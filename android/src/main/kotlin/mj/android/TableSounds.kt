package mj.android

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import kotlinx.coroutines.flow.StateFlow
import mj.android.net.ClientState
import mj.android.net.Connection
import mj.rules.api.RoundEvent

internal enum class TableSound(val resource: Int, val delayMillis: Long) {
    DISCARD(R.raw.discard, 320),
    PENG(R.raw.peng, 260),
    GANG(R.raw.gang, 260),
    HU(R.raw.hu, 260),
}

internal data class SoundBatch(val roomId: String, val seen: Long, val sounds: List<TableSound>)

/** 进入房间、重连或重新打开音效时以当前队列为基线。无声事件也推进已播位置。 */
internal fun ClientState.soundBatch(previous: SoundBatch?): SoundBatch? {
    val id = room?.roomId ?: return null
    if (!soundEnabled || connection != Connection.ONLINE || resync) return null
    val latest = events.lastOrNull()?.id ?: 0
    if (previous?.roomId != id) return SoundBatch(id, latest, emptyList())

    val discard = events.indexOfLast { it.event is RoundEvent.Discarded }
    val sounds = events.mapIndexedNotNull { index, item ->
        if (item.id <= previous.seen) return@mapIndexedNotNull null
        when (val event = item.event) {
            is RoundEvent.Discarded -> TableSound.DISCARD.takeIf { index == discard }
            is RoundEvent.Melded -> if (event.meld.kind.isGang) TableSound.GANG else TableSound.PENG
            is RoundEvent.Won -> TableSound.HU
            else -> null
        }
    }
    return SoundBatch(id, latest, sounds)
}

internal suspend fun playTableSounds(context: Context, states: StateFlow<ClientState>) {
    var previous: SoundBatch? = null
    var player: TablePlayer? = null
    try {
        states.collect { state ->
            val batch = state.soundBatch(previous)
            if (batch?.roomId != previous?.roomId) {
                player?.close()
                player = batch?.let { TablePlayer(context) }
            }
            if (batch != null) player?.play(batch.sounds)
            previous = batch
        }
    } finally {
        player?.close()
    }
}

private const val SPACING_MILLIS = 80L

/** 落字声不能抢在落牌声之前。新弃牌替换待播的旧弃牌，不为取消的声音留空。 */
internal class SoundTiming {
    private var discardAt = 0L
    private var shoutAt = 0L

    fun schedule(sound: TableSound, now: Long): Long {
        val target = now + sound.delayMillis
        if (sound == TableSound.DISCARD) {
            discardAt = maxOf(target, shoutAt + SPACING_MILLIS)
            return discardAt
        }
        shoutAt = maxOf(target, maxOf(discardAt, shoutAt) + SPACING_MILLIS)
        return shoutAt
    }
}

private class TablePlayer(context: Context) {
    private val thread = HandlerThread("TableSounds").apply { start() }
    private val handler = Handler(thread.looper)
    private var pool: SoundPool? = null
    private val samples = mutableMapOf<TableSound, Int>()
    private val loaded = mutableSetOf<Int>()
    private val timing = SoundTiming()
    private val discard = Runnable { playSample(TableSound.DISCARD) }

    init {
        handler.post { runCatching { preload(context) } }
    }

    private fun preload(context: Context) {
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        val audio = SoundPool.Builder().setMaxStreams(4).setAudioAttributes(attributes).build()
        pool = audio
        audio.setOnLoadCompleteListener { _, sample, status ->
            if (status == 0) loaded += sample
        }
        for (sound in TableSound.entries) {
            runCatching { samples[sound] = audio.load(context, sound.resource, 1) }
        }
    }

    fun play(sounds: List<TableSound>) {
        val now = SystemClock.uptimeMillis()
        for (sound in sounds) {
            val at = timing.schedule(sound, now)
            if (sound == TableSound.DISCARD) {
                handler.removeCallbacks(discard)
                handler.postAtTime(discard, at)
            } else {
                handler.postAtTime({ playSample(sound) }, at)
            }
        }
    }

    private fun playSample(sound: TableSound) {
        val sample = samples[sound] ?: return
        if (sample in loaded) runCatching { pool?.play(sample, 1f, 1f, 1, 0, 1f) }
    }

    fun close() {
        handler.removeCallbacksAndMessages(null)
        handler.post { runCatching { pool?.release() } }
        thread.quitSafely()
    }
}
