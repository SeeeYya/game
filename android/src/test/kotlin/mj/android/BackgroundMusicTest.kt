package mj.android

import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Looper
import kotlin.test.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.ShadowMediaPlayer.State

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackgroundMusicTest {
    private val context = RuntimeEnvironment.getApplication()
    private val audio = shadowOf(context.getSystemService(AudioManager::class.java))
    private val states = MutableStateFlow(Fixtures.state)
    private val players = mutableListOf<ShadowMediaPlayer>()
    private lateinit var current: MediaPlayer
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    @BeforeTest fun prepare() {
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(197_000, 0) }
        ShadowMediaPlayer.setCreateListener { player, shadow ->
            current = player
            players += shadow
        }
    }

    @AfterTest fun stop() = scope.cancel()

    private fun focus(change: Int) = audio.lastAudioFocusRequest.listener.onAudioFocusChange(change)

    @Test fun loopsUntilSwitchedOffAndResumesWhereItStopped() {
        scope.launch { BackgroundMusic(context).play(states) }
        val first = players.single()
        assertEquals(State.STARTED, first.state)
        assertTrue(current.isLooping)
        first.setCurrentPosition(42_000)

        // 无关的状态更新不重建播放器。
        states.value = states.value.copy(latency = 99)
        assertEquals(1, players.size)

        states.value = states.value.copy(musicEnabled = false)
        assertEquals(State.END, first.state)
        assertNotNull(audio.lastAbandonedAudioFocusRequest)

        states.value = states.value.copy(musicEnabled = true)
        assertEquals(State.STARTED, players.last().state)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(42_000, players.last().currentPositionRaw)
    }

    @Test fun pausesWhileAnotherAppHoldsFocus() {
        scope.launch { BackgroundMusic(context).play(states) }
        val player = players.single()
        focus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(State.PAUSED, player.state)
        focus(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(State.STARTED, player.state)
        focus(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(State.PAUSED, player.state)
    }

    @Test fun staysSilentWhenFocusIsDenied() {
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        scope.launch { BackgroundMusic(context).play(states) }
        assertNotEquals(State.STARTED, players.single().state)
    }
}
