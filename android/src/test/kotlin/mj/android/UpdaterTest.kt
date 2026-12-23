package mj.android

import android.app.Application
import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.test.*
import mj.android.net.Connection
import mj.android.ui.visible
import mj.android.update.Release
import mj.android.update.UpdateState
import mj.android.update.UpdateStep
import mj.android.update.Updater
import mj.shared.MjJson
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdaterTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val apk = ByteArray(300_000) { (it * 31).toByte() }
    private val release = Release(
        60, "0.1.60+abc", file = "app-60.apk", size = apk.size.toLong(),
        sha256 = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) },
    )

    private fun MockWebServer.manifest(release: Release) =
        enqueue(MockResponse().setBody(MjJson.encodeToString(Release.serializer(), release)))

    private fun Updater.await(vararg steps: UpdateStep) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (state.value.step !in steps) {
            check(System.nanoTime() < deadline) { "超时：${state.value}" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun serve(current: Int = 55, block: MockWebServer.(Updater) -> Unit) = MockWebServer().use {
        it.start()
        it.block(Updater(app, it.url("/").toString().trimEnd('/'), current))
    }

    @Test fun downloadsVerifiesAndOpensInstaller() = serve { updater ->
        manifest(release)
        enqueue(MockResponse().setBody(Buffer().write(apk)))
        updater.checkNow()
        updater.await(UpdateStep.AVAILABLE)
        assertFalse(updater.state.value.required)
        updater.download()
        updater.await(UpdateStep.READY)
        assertContentEquals(apk, updater.target(release).readBytes())
        assertEquals(listOf("/app/version.json", "/app/app-60.apk"), List(2) { takeRequest().path })
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val packages = shadowOf(app.packageManager)
        packages.setCanRequestPackageInstalls(false)
        updater.install(activity)
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, shadowOf(activity).nextStartedActivity.action)
        updater.resume(activity)
        assertNull(shadowOf(activity).nextStartedActivity)
        assertNotNull(updater.state.value.error)
        updater.install(activity)
        shadowOf(activity).nextStartedActivity
        packages.setCanRequestPackageInstalls(true)
        updater.resume(activity)
        val intent = shadowOf(activity).nextStartedActivity
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertEquals("${app.packageName}.updates", intent.data!!.authority)
        assertNotEquals(0, intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    @Test fun rejectsTamperedPackageAndAllowsRetry() = serve { updater ->
        manifest(release)
        enqueue(MockResponse().setBody(Buffer().write(apk.copyOf().also { it[9]++ })))
        enqueue(MockResponse().setBody(Buffer().write(apk)))
        updater.checkNow()
        updater.await(UpdateStep.AVAILABLE)
        updater.download()
        updater.await(UpdateStep.AVAILABLE)
        assertEquals("安装包校验失败，请重新下载", updater.state.value.error)
        assertFalse(updater.target(release).exists())
        updater.download()
        updater.await(UpdateStep.READY)
    }

    @Test fun sameVersionIsLatestAndServerErrorIsQuiet() = serve(current = 60) { updater ->
        manifest(release)
        updater.checkNow()
        updater.await(UpdateStep.LATEST)
        enqueue(MockResponse().setResponseCode(404))
        updater.checkNow()
        updater.await(UpdateStep.CHECK_FAILED)
        assertNull(updater.state.value.release)
    }

    @Test fun requiredUpdateCannotBeDismissed() = serve { updater ->
        manifest(release.copy(minVersionCode = 56))
        updater.checkNow(asked = false)
        updater.await(UpdateStep.AVAILABLE)
        updater.dismiss()
        assertTrue(updater.state.value.required)
        assertTrue(updater.state.value.visible(Fixtures.state))
    }

    @Test fun automaticPromptWaitsUntilOutOfRoom() {
        val update = UpdateState(UpdateStep.AVAILABLE, release)
        assertTrue(update.visible(Fixtures.state))
        assertFalse(update.visible(Fixtures.state.copy(connection = Connection.AUTHENTICATING)))
        assertFalse(update.visible(Fixtures.state.copy(roomId = "123456")))
        assertTrue(update.copy(asked = true).visible(Fixtures.state.copy(roomId = "123456")))
        assertFalse(update.copy(dismissed = true).visible(Fixtures.state))
    }
}
