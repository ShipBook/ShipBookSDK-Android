package io.shipbook.shipbooksdk

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.shipbook.shipbooksdk.Appenders.BaseAppender
import io.shipbook.shipbooksdk.Appenders.Config
import io.shipbook.shipbooksdk.Appenders.SBCloudAppender
import io.shipbook.shipbooksdk.Models.BaseLog
import io.shipbook.shipbooksdk.Models.Exception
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
import java.util.concurrent.CountDownLatch

// The watchdog runs on the real clock and the real main thread, so every stall here lasts seconds and the class takes over a minute.
@RunWith(AndroidJUnit4::class)
class AnrManagerTest {
    class CheckoutActivity : Activity()

    private val reportingOff = """{ "appenders": [], "loggers": [], "exceptionReportDisabled": true }"""
    private val productionUrl = ConnectionClient.baseUrl
    private val pushed = CopyOnWriteArrayList<BaseLog>()
    private val anrs get() = pushed.filterIsInstance<Exception>()
    private val stalls = mutableListOf<CountDownLatch>()
    private lateinit var application: Application
    private var app: ActivityScenario<CheckoutActivity>? = null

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
        stalls.forEach { it.countDown() }
        app?.close()
        AnrManager.stop()
        AnrManager.isDebuggerConnected = Debug::isDebuggerConnected
        runBlocking(SessionManager.threadContext) {}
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

    private fun startSdk(appKey: String = "appKey") {
        SessionManager.login(application, "appId", appKey, null)
        LogManager.appenders["test"] = object : BaseAppender("test", null) {
            override fun update(config: Config?) {}
            override fun push(log: BaseLog) { pushed.add(log) }
        }
    }

    private fun openApp() = ActivityScenario.launch(CheckoutActivity::class.java).also { app = it }

    private fun pay(done: CountDownLatch) = done.await()

    private fun stallMainThread(): CountDownLatch {
        val done = CountDownLatch(1)
        stalls.add(done)
        Handler(Looper.getMainLooper()).post { pay(done) }
        return done
    }

    private fun await(app: ActivityScenario<CheckoutActivity>, state: Lifecycle.State) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (app.state != state && SystemClock.uptimeMillis() < deadline) Thread.sleep(20)
        assertEquals(state, app.state)
    }

    private fun awaitAnrs(count: Int) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (anrs.size < count && SystemClock.uptimeMillis() < deadline) Thread.sleep(20)
        assertEquals(count, anrs.size)
    }

    @Test
    fun aStalledMainThreadGivesOneRow() {
        startSdk()
        openApp()
        val stalledAt = SystemClock.uptimeMillis()
        stallMainThread()

        awaitAnrs(1)
        val reportedAfter = SystemClock.uptimeMillis() - stalledAt
        Thread.sleep(2500)

        val anr = anrs.single()
        assertEquals("ANR", anr.name)
        assertEquals("The main thread did not respond for 5 seconds", anr.reason)
        assertTrue("the stack shows where the main thread is stuck", anr.stackTrace.any { it.declaringClass == AnrManagerTest::class.java.name && it.methodName == "pay" })
        assertTrue("the stack is the main thread's", anr.stackTrace.any { it.declaringClass == "android.app.ActivityThread" && it.methodName == "main" })
        assertEquals(BaseLog.ThreadInfo(Looper.getMainLooper().thread.name, Looper.getMainLooper().thread.id, true), anr.threadInfo)
        assertTrue("reported ${reportedAfter}ms after the stall began", reportedAfter in 5000..8000)
    }

    @Test
    fun theRowIsOnDiskWhileTheMainThreadIsStillStalled() {
        startSdk()
        val cloud = LogManager.appenders["cloud"] as SBCloudAppender
        openApp()
        stallMainThread()

        awaitAnrs(1)

        val saved = cloud.loadFromFile(cloud.file).flatMap { it.logs }.filterIsInstance<Exception>().single()
        assertEquals("ANR", saved.name)
        assertEquals("The main thread did not respond for 5 seconds", saved.reason)
        assertEquals(anrs.single().stackTrace.map { it.declaringClass to it.methodName }, saved.stackTrace.map { it.declaringClass to it.methodName })
    }

    @Test
    fun aMainThreadThatAnswersInTimeIsNotReported() {
        startSdk()
        openApp()

        repeat(2) {
            val done = stallMainThread()
            Thread.sleep(3500)
            done.countDown()
        }
        Thread.sleep(1500)

        assertEquals(emptyList<Exception>(), anrs)
    }

    @Test
    fun aSecondStallAfterRecoveryGivesASecondRow() {
        startSdk()
        openApp()
        val first = stallMainThread()
        awaitAnrs(1)

        first.countDown()
        Thread.sleep(1500)
        stallMainThread()

        awaitAnrs(2)
    }

    @Test
    fun nothingIsReportedInTheBackgroundAndWatchingResumesOnReturn() {
        startSdk()
        val app = openApp()

        // Home and back as a user goes: moveToState would cover the screen with another activity of this same app.
        application.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await(app, Lifecycle.State.CREATED)
        val inBackground = stallMainThread()
        Thread.sleep(7000)
        assertEquals(emptyList<Exception>(), anrs)

        inBackground.countDown()
        application.startActivity(Intent.makeMainActivity(ComponentName(application, CheckoutActivity::class.java)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await(app, Lifecycle.State.RESUMED)
        stallMainThread()
        awaitAnrs(1)
    }

    @Test
    fun nothingIsReportedWhileADebuggerIsAttached() {
        AnrManager.isDebuggerConnected = { true }
        startSdk()
        openApp()

        stallMainThread()
        Thread.sleep(7000)
        assertEquals(emptyList<Exception>(), anrs)

        AnrManager.isDebuggerConnected = { false }
        awaitAnrs(1)
    }

    @Test
    fun nothingIsReportedOnceExceptionReportingIsOff() {
        startSdk()
        openApp()

        StorageManager.setString("config", reportingOff)
        startSdk("otherAppKey")
        stallMainThread()
        Thread.sleep(7000)

        assertEquals(emptyList<Exception>(), anrs)
    }
}
