package io.shipbook.shipbooksdk

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import io.shipbook.shipbooksdk.Models.BaseLog
import io.shipbook.shipbooksdk.Models.Exception
import io.shipbook.shipbooksdk.Networking.SessionManager
import io.shipbook.shipbooksdk.Util.toInternal
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

internal object AnrManager : Application.ActivityLifecycleCallbacks {
    private const val NAME = "ANR"
    private const val REASON = "The main thread did not respond for 5 seconds"
    private const val CHECK_INTERVAL = 1000L
    private const val CHECKS_UNTIL_ANR = 5

    private val TAG = AnrManager::class.java.simpleName
    private val mainHandler = Handler(Looper.getMainLooper())
    private val shownActivities = HashSet<Int>()
    private var watchdog: Thread? = null

    // Tests replace it, as they can't attach a debugger.
    @Volatile
    var isDebuggerConnected: () -> Boolean = Debug::isDebuggerConnected

    @Synchronized
    fun start() {
        val application = SessionManager.application!!
        application.unregisterActivityLifecycleCallbacks(this)
        application.registerActivityLifecycleCallbacks(this)
    }

    @Synchronized
    fun stop() {
        SessionManager.application!!.unregisterActivityLifecycleCallbacks(this)
        shownActivities.clear()
        watchdog?.interrupt()
        watchdog = null
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = shown(activity)

    override fun onActivityStarted(activity: Activity) = shown(activity)

    override fun onActivityStopped(activity: Activity) = hidden(activity)

    override fun onActivityDestroyed(activity: Activity) = hidden(activity)

    override fun onActivityResumed(activity: Activity) {}

    override fun onActivityPaused(activity: Activity) {}

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

    @Synchronized
    private fun shown(activity: Activity) {
        shownActivities.add(System.identityHashCode(activity))
        if (watchdog != null) return
        watchdog = thread(isDaemon = true, name = "shipbook-anr") {
            val answered = AtomicBoolean(true)
            val answer = Runnable { answered.set(true) }
            var unansweredChecks = 0
            try {
                while (true) {
                    Thread.sleep(CHECK_INTERVAL)
                    if (answered.getAndSet(false)) {
                        unansweredChecks = 0
                        mainHandler.post(answer)
                        continue
                    }
                    // A breakpoint stops the main thread too, so checks made under a debugger don't count.
                    if (isDebuggerConnected()) continue
                    unansweredChecks++
                    // Only the check that reaches the limit reports, so one stall gives one row however long it lasts.
                    if (unansweredChecks != CHECKS_UNTIL_ANR) continue
                    InnerLog.e(TAG, REASON)
                    val mainThread = Looper.getMainLooper().thread
                    LogManager.push(Exception(NAME, REASON, mainThread.stackTrace.toInternal(), threadInfo = BaseLog.ThreadInfo(mainThread.name, mainThread.id, true)))
                }
            }
            catch (e: InterruptedException) {
                mainHandler.removeCallbacks(answer)
            }
        }
    }

    @Synchronized
    private fun hidden(activity: Activity) {
        shownActivities.remove(System.identityHashCode(activity))
        if (shownActivities.isNotEmpty()) return
        watchdog?.interrupt()
        watchdog = null
    }
}
