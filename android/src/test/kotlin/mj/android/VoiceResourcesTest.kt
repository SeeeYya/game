package mj.android

import kotlin.test.*
import mj.android.data.Voice
import mj.rules.api.Tiles
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoiceResourcesTest {
    private fun checkClip(sound: TableSound, voice: Voice, name: String) {
        val resources = RuntimeEnvironment.getApplication().resources
        val id = sound.resource(voice)
        assertEquals(name, resources.getResourceEntryName(id))
        resources.openRawResource(id).use { assertTrue(it.read() >= 0, name) }
    }

    @Test fun bothVoicesUseTheSameDiscardAndDrawRecordings() {
        for (voice in Voice.entries) {
            checkClip(TableSound.DISCARD, voice, "sfx_discard")
            checkClip(TableSound.DRAW, voice, "sfx_draw")
        }
    }

    @Test fun everyTableSoundUsesAnExistingRecording() {
        val resources = RuntimeEnvironment.getApplication().resources
        for (sound in TableSound.entries) for (voice in Voice.entries) {
            val path = resources.getString(sound.resource(voice))
            assertTrue(path.endsWith(".mp3") || path.endsWith(".m4a"), path)
        }
    }

    @Test fun everyTileHasBothRecordings() {
        fun check(code: String, female: Int, male: String) {
            val sound = TableSound.report(Tiles.parse(code).single())
            checkClip(sound, Voice.FEMALE, "voice_f_$female")
            checkClip(sound, Voice.MALE, "voice_m_$male")
        }
        for (rank in 1..9) {
            check("${rank}w", 10 + rank, "2_$rank")
            check("${rank}s", rank, "3_$rank")
            check("${rank}p", 20 + rank, "1_$rank")
        }
        check("1z", 71, "4_5")
        check("2z", 81, "4_6")
        check("3z", 91, "4_7")
    }

    @Test fun callsUseTheSelectedVoice() {
        for (sound in listOf(TableSound.CALL_PENG, TableSound.CALL_GANG, TableSound.CALL_ZIMO, TableSound.CALL_HU)) {
            val name = sound.name.removePrefix("CALL_").lowercase()
            checkClip(sound, Voice.FEMALE, "call_f_$name")
            checkClip(sound, Voice.MALE, "call_m_$name")
        }
    }
}
