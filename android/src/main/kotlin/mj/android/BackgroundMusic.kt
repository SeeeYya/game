package mj.android

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import mj.android.net.ClientState

// 音乐平均响度高于男声报牌，压低约 10 dB，避免盖过语音。
private const val MUSIC_VOLUME = .3f

private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

/** 循环播放背景音乐。切到后台或关闭开关时释放播放器，回来后从原位置继续。 */
internal class BackgroundMusic(private val context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var position = 0

    suspend fun play(states: Flow<ClientState>) {
        states.map { it.musicEnabled }.distinctUntilChanged().collectLatest { if (it) loop() }
    }

    private suspend fun loop() {
        val player = runCatching {
            MediaPlayer.create(context, R.raw.bgm, attributes, audio.generateAudioSessionId())
        }.getOrNull() ?: return
        try {
            player.isLooping = true
            player.setVolume(MUSIC_VOLUME, MUSIC_VOLUME)
            player.seekTo(position)
            // 来电等短暂占用结束后会重新得到焦点。其他应用长期占用时不再抢回，重新进入游戏才恢复。
            audio.focusChanges().collect { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_GAIN -> player.start()
                    AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT ->
                        if (player.isPlaying) player.pause()
                }
            }
        } finally {
            position = player.currentPosition
            player.release()
        }
    }
}

/** 收集期间持有音频焦点。首个值是申请结果，短暂提示音由系统自动压低音量，不会收到通知。 */
private fun AudioManager.focusChanges(): Flow<Int> = callbackFlow {
    val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { trySend(it) }.build()
    if (requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) trySend(AudioManager.AUDIOFOCUS_GAIN)
    awaitClose { abandonAudioFocusRequest(request) }
}
