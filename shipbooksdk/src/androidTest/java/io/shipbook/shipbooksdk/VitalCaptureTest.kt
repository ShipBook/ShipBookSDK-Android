package io.shipbook.shipbooksdk

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.shipbook.shipbooksdk.Appenders.BaseAppender
import io.shipbook.shipbooksdk.Appenders.Config
import io.shipbook.shipbooksdk.Appenders.SBCloudAppender
import io.shipbook.shipbooksdk.Models.ActivityEvent
import io.shipbook.shipbooksdk.Models.BaseLog
import io.shipbook.shipbooksdk.Models.ConfigResponse
import io.shipbook.shipbooksdk.Models.Message
import io.shipbook.shipbooksdk.Models.Severity
import io.shipbook.shipbooksdk.Models.VitalEvent
import io.shipbook.shipbooksdk.Models.VitalName
import io.shipbook.shipbooksdk.Networking.ConnectionClient
import io.shipbook.shipbooksdk.Networking.SessionManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

// Vitals are measured on a real activity, its real window and the real clock, so each test waits for frames to be drawn.
@RunWith(AndroidJUnit4::class)
class VitalCaptureTest {
    class ShopActivity : Activity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            setContentView(object : View(this) {
                // Asks for the next draw from every draw, so the window keeps having frames to count.
                override fun onDraw(canvas: Canvas) {
                    invalidate()
                }
            })
        }
    }

    private val starts = setOf(VitalName.ColdStart, VitalName.WarmStart)
    private val productionUrl = ConnectionClient.baseUrl
    private val pushed = CopyOnWriteArrayList<BaseLog>()
    private val vitals get() = pushed.filterIsInstance<VitalEvent>()
    private lateinit var application: Application
    private var app: ActivityScenario<ShopActivity>? = null

    @Before
    fun setUp() {
        application = ApplicationProvider.getApplicationContext<Context>() as Application
        SessionManager.application = application
        SessionManager.login = null
        deleteSaved()
        LogManager.clear()
        // A closed port: the start below logs in, and that must stay off the real server.
        ConnectionClient.baseUrl = "http://127.0.0.1:1/"
    }

    @After
    fun tearDown() {
        app?.close()
        settle()
        ConnectionClient.baseUrl = productionUrl
        LogManager.clear()
        SessionManager.login = null
        SessionManager.token = null
        SessionManager.sessionLink = null
        deleteSaved()
    }

    private fun deleteSaved() {
        StorageManager.remove("config")
        StorageManager.remove("pause")
        listOf("CloudQueue.log", "TempCloudQueue.log").forEach { File(application.filesDir, it).delete() }
    }

    private fun settle() = runBlocking(SessionManager.threadContext) {}

    private fun answer(chosen: Boolean?) = ConfigResponse(
        listOf(ConfigResponse.AppenderResponse("SBCloudAppender", "cloud", mapOf("flushSeverity" to "Verbose"))),
        listOf(ConfigResponse.LoggerResponse("", Severity.Verbose, appenderRef = "cloud")),
        monitoringChosen = chosen)

    // The config saved by an earlier launch is how the SDK knows the last answer when it starts.
    private fun startSdk(lastAnswer: Boolean? = null) {
        StorageManager.setString("config", answer(lastAnswer).toJson().toString())
        SessionManager.login(application, "appId", "appKey", null)
        LogManager.appenders["test"] = object : BaseAppender("test", null) {
            override fun update(config: Config?) {}
            override fun push(log: BaseLog) { pushed.add(log) }
        }
    }

    private fun openShop() = ActivityScenario.launch(ShopActivity::class.java).also { app = it }

    private fun await(app: ActivityScenario<ShopActivity>, state: Lifecycle.State) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (app.state != state && SystemClock.uptimeMillis() < deadline) Thread.sleep(20)
        assertEquals(state, app.state)
    }

    private fun awaitVital(name: VitalName): VitalEvent {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (vitals.none { it.name == name } && SystemClock.uptimeMillis() < deadline) Thread.sleep(20)
        assertTrue("a $name row among $vitals", vitals.any { it.name == name })
        return vitals.first { it.name == name }
    }

    private fun letItDraw() = Thread.sleep(700)

    private fun resumedRow() = pushed.indexOfFirst { it is ActivityEvent && it.event == "onActivityResumed" && it.name == ShopActivity::class.java.name }

    @Test
    fun aScreenSendsItsStartAndItsLoadAfterItsOwnResumedRow() {
        startSdk()
        openShop()

        val load = awaitVital(VitalName.ScreenLoad)
        letItDraw()

        val start = vitals.single { it.name in starts }
        assertEquals(listOf(start, load), vitals)
        assertTrue("the resumed row comes first in $pushed", resumedRow() in 0 until pushed.indexOf(start))
        assertTrue("a start of ${start.value}ms", start.value in 0.0..60_000.0)
        assertTrue("a load of ${load.value}ms", load.value in 0.0..10_000.0)
    }

    @Test
    fun withoutAnAnswerNoFramesAreCounted() {
        startSdk()
        val app = openShop()
        awaitVital(VitalName.ScreenLoad)
        letItDraw()

        app.moveToState(Lifecycle.State.STARTED)
        letItDraw()

        assertEquals(emptyList<VitalEvent>(), vitals.filter { it.name == VitalName.Frames })
    }

    @Test
    fun aDeviceThatIsNotChosenSendsNoVitals() {
        startSdk(false)
        val app = openShop()
        await(app, Lifecycle.State.RESUMED)
        letItDraw()

        app.moveToState(Lifecycle.State.STARTED)
        letItDraw()

        assertTrue("the screen was seen in $pushed", resumedRow() >= 0)
        assertEquals(emptyList<VitalEvent>(), vitals)
    }

    @Test
    fun aChosenDeviceSendsItsFramesWhenTheScreenIsPaused() {
        startSdk(true)
        val app = openShop()
        awaitVital(VitalName.ScreenLoad)
        letItDraw()

        app.moveToState(Lifecycle.State.STARTED)

        val frames = awaitVital(VitalName.Frames)
        val before = pushed.subList(0, pushed.indexOf(frames))
        assertTrue("$frames", frames.value >= 5)
        val slow = frames.slow!!
        assertTrue("$frames", frames.frozen!! <= slow && slow <= frames.value)
        assertTrue("the frames row comes before the next screen's row in $pushed", before.filterIsInstance<ActivityEvent>().filter { it.event == "onActivityResumed" }.all { it.name == ShopActivity::class.java.name })
        assertTrue("the screen's own resumed row comes first in $pushed", resumedRow() in before.indices)
    }

    @Test
    fun framesAreCountedFromTheAnswerThatChoosesTheDevice() {
        startSdk()
        val app = openShop()
        awaitVital(VitalName.ScreenLoad)

        VitalManager.config(answer(true))
        letItDraw()
        app.moveToState(Lifecycle.State.STARTED)

        assertTrue(awaitVital(VitalName.Frames).value >= 5)
    }

    @Test
    fun anAnswerThatNoLongerChoosesTheDeviceStopsTheCount() {
        startSdk(true)
        val app = openShop()
        awaitVital(VitalName.ScreenLoad)
        letItDraw()

        VitalManager.config(answer(false))
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        app.moveToState(Lifecycle.State.STARTED)
        letItDraw()

        assertEquals(emptyList<VitalEvent>(), vitals.filter { it.name == VitalName.Frames })
    }

    @Test
    fun comingBackToTheFrontIsAWarmStartAndNotAnotherLoad() {
        startSdk()
        val app = openShop()
        awaitVital(VitalName.ScreenLoad)
        application.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await(app, Lifecycle.State.CREATED)
        pushed.clear()

        application.startActivity(Intent(application, ShopActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        await(app, Lifecycle.State.RESUMED)

        val start = awaitVital(VitalName.WarmStart)
        letItDraw()
        assertEquals(listOf(start), vitals)
        assertTrue("the resumed row comes first in $pushed", resumedRow() in 0 until pushed.indexOf(start))
        assertTrue("a start of ${start.value}ms", start.value in 0.0..10_000.0)
    }

    @Test
    fun aVitalIsSavedWithTheEventsWhenALogFlushesThem() {
        startSdk()
        val cloud = LogManager.appenders["cloud"] as SBCloudAppender
        openShop()
        val load = awaitVital(VitalName.ScreenLoad)

        LogManager.push(Message(Severity.Error, "checkout failed", "shop"))
        settle()

        assertTrue(cloud.loadFromFile(cloud.file).flatMap { it.logs }.contains(load))
    }
}
