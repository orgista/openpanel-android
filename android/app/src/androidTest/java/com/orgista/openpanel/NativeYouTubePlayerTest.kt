package com.orgista.openpanel

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Emulator proof with the network: the isolated player plays a real approved video with the app's WebView UI
 * blanked, cannot navigate, open windows or reach any app interface, and locked surfaces end playback.
 */
class NativeYouTubePlayerTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val output = File(context.getExternalFilesDir(null), "native-youtube").apply { mkdirs() }
    private val videoId = "Rf71QRZtVME"
    private lateinit var activity: MainActivity
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var runtime: PanelRuntime

    @Before fun launch() {
        assertTrue("Emulator only", android.os.Build.FINGERPRINT.contains("generic") || android.os.Build.MODEL.contains("sdk"))
        KioskState.setMode(context, "companion")
        scenario = ActivityScenario.launch(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        scenario.onActivity { activity = it }
        runtime = PanelRuntime.get(context)
        val source = JSONObject().put("id", "video:$videoId").put("kind", "video").put("sourceId", videoId).put("sourceLabel", videoId)
            .put("title", "School Supplies in Spanish for Kids").put("addedAt", 1)
        runBlocking {
            val values = mapOf("openpanel.youtube.v2" to JSONArray().put(source).toString(), "openpanel.video-rewards.v1" to "{}",
                "openpanel.appMode.v1" to "companion", "openpanel.standalone.onboarded.v1" to "1")
            if (!runtime.store.snapshot().imported) runtime.store.importWebState(values)
            runtime.store.updateState(values + mapOf(NativeYouTubeRepository.PROGRESS to null, NativeYouTubeRepository.HISTORY to null)) {}
        }
    }

    @After fun close() {
        scenario.close()
    }

    private fun cover(): ViewGroup? { var view: ViewGroup? = null; instrumentation.runOnMainSync { view = activity.findViewById(R.id.native_youtube) }; return view }
    private fun coverVisible(): Boolean { var visible = false; instrumentation.runOnMainSync { visible = activity.findViewById<View>(R.id.native_youtube)?.visibility == View.VISIBLE }; return visible }

    private fun player(): WebView? {
        var found: WebView? = null
        instrumentation.runOnMainSync {
            fun search(view: View) { if (view is WebView) found = view else if (view is ViewGroup) for (i in 0 until view.childCount) search(view.getChildAt(i)) }
            activity.findViewById<View>(R.id.native_youtube)?.let(::search)
        }
        return found
    }

    private fun js(view: WebView, script: String): String {
        val latch = CountDownLatch(1)
        var result = ""
        instrumentation.runOnMainSync { view.evaluateJavascript(script) { result = it; latch.countDown() } }
        assertTrue("Player callback", latch.await(8, TimeUnit.SECONDS))
        return result
    }

    private fun waitFor(timeout: Long, message: String, check: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeout
        while (SystemClock.elapsedRealtime() < deadline) { if (check()) return; SystemClock.sleep(250) }
        fail(message)
    }

    private fun open() {
        instrumentation.runOnMainSync {
            activity.nativeYouTube().open(HomeAction.YouTube(YouTubeShelfSource("video:$videoId", "video", videoId, videoId, "School Supplies in Spanish for Kids")), YouTubeShelfRepository())
        }
        waitFor(5_000, "Native player shown") { coverVisible() && player() != null }
    }

    @Test fun approvedVideoPlaysAndRecordsProgressWithoutTheWebUi() {
        open()
        val view = player()!!
        waitFor(30_000, "Player page ready") { js(view, "location.origin") == "\"${YouTubePlayback.PLAYER_ORIGIN}\"" }
        var poll: YouTubePlayerPoll? = null
        waitFor(90_000, "Video never started playing") {
            poll = YouTubePlayerPoll.parse(js(view, "window.openpanelPlayer?window.openpanelPlayer.poll():null"))
            poll?.ready == true && poll?.state == 1 && (poll?.sample?.position ?: 0.0) > 3.0
        }
        assertEquals(videoId, poll!!.sample!!.videoId)
        SystemClock.sleep(2_000)
        var size = ""
        instrumentation.runOnMainSync { size = "${view.width}x${view.height} shown=${view.isShown}" }
        val frame = js(view, "(() => { const r = document.querySelector('iframe').getBoundingClientRect(); return r.width + 'x' + r.height + ' window ' + innerWidth + 'x' + innerHeight + ' css ' + getComputedStyle(document.querySelector('iframe')).width })()")
        val shot = instrumentation.uiAutomation.takeScreenshot()
        var lit = 0
        for (x in shot.width / 4 until shot.width * 3 / 4 step 16) for (y in shot.height / 4 until shot.height * 3 / 4 step 16) {
            val pixel = shot.getPixel(x, y)
            if (android.graphics.Color.red(pixel) + android.graphics.Color.green(pixel) + android.graphics.Color.blue(pixel) > 60) lit++
        }
        java.io.FileOutputStream(File(output, "player-playing.png")).use { shot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("Video picture visible (view $size, iframe $frame, lit $lit)", lit > 20)
        // Back closes playback and progress reaches PanelStore in the web's format.
        instrumentation.runOnMainSync { activity.onBackPressedDispatcher.onBackPressed() }
        waitFor(5_000, "Back closes the player") { !coverVisible() }
        waitFor(10_000, "Progress saved") {
            YouTubePlayback.progress(runBlocking { runtime.store.snapshot() }.values[NativeYouTubeRepository.PROGRESS])[videoId]?.position?.let { it > 3 } == true
        }
    }

    @Test fun playerCannotEscapeOrReachTheApp() {
        open()
        val view = player()!!
        waitFor(30_000, "Player page ready") { js(view, "document.readyState") == "\"complete\"" }
        assertEquals("\"undefined undefined undefined undefined undefined\"", js(view,
            "[typeof window.androidBridge, typeof window.Capacitor, typeof window.CapacitorCookiesAndroidInterface, typeof window.CapacitorHttpAndroidInterface, typeof window.AndroidInterface].join(' ')"))
        val frame = js(view, "(() => { const f = document.querySelectorAll('iframe'); return f.length + '|' + f[0].getAttribute('sandbox') + '|' + new URL(f[0].src).host })()")
        assertEquals("\"1|allow-scripts allow-same-origin allow-presentation|www.youtube-nocookie.com\"", frame)
        assertEquals("\"null\"", js(view, "String(window.open('https://example.com/'))"))
        js(view, "location.href = 'https://example.com/'; true")
        SystemClock.sleep(2_000)
        assertEquals("\"${YouTubePlayback.PLAYER_ORIGIN}\"", js(view, "location.origin"))
        js(view, "document.querySelector('iframe').src = 'intent://watch#Intent;scheme=vnd.youtube;end'; true")
        SystemClock.sleep(2_000)
        assertEquals("\"${YouTubePlayback.PLAYER_ORIGIN}\"", js(view, "location.origin"))
        assertTrue("Player still in front", coverVisible())
        var resumed = false
        instrumentation.runOnMainSync { resumed = activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) }
        assertTrue("No other activity opened", resumed)
        assertTrue(device.takeScreenshot(File(output, "player-escape-blocked.png")))
    }

    @Test fun lockedSurfacesEndPlayback() {
        open()
        instrumentation.runOnMainSync { activity.onHomeSurfaceChanged("time-lock") }
        waitFor(5_000, "Time lock closes the player") { !coverVisible() }
        assertNotNull(cover())
    }
}
