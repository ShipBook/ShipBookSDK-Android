package io.shipbook.shipbooksdk

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.View
import android.view.ViewTreeObserver
import android.view.Window
import androidx.annotation.RequiresApi
import io.shipbook.shipbooksdk.Models.ConfigResponse
import io.shipbook.shipbooksdk.Models.VitalEvent
import io.shipbook.shipbooksdk.Models.VitalName
import io.shipbook.shipbooksdk.Networking.SessionManager
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch

@OptIn(DelicateCoroutinesApi::class)
internal object VitalManager : Application.ActivityLifecycleCallbacks {
    private const val MAX_START = 60_000L
    private const val FROZEN_FRAME = 700_000_000L

    private val TAG = VitalManager::class.java.simpleName
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val frameHandler by lazy { Handler(HandlerThread("shipbook-frames").apply { start() }.looper) }

    // What the last config answer said about this device; null when no answer said anything.
    @Volatile
    private var chosen: Boolean? = null
    private var started = false
    private var processStart = 0L
    // Stays true when it can't be read, as a process is far more often started by a person than not.
    @Volatile
    private var startedByPerson = true

    // Everything below is touched on the main thread only.
    private var launching = true
    private var inBackground = true
    private var frontSince: Long? = null
    private val loading = HashMap<Activity, Long>()
    private val visible = HashSet<Activity>()
    private val resumed = HashSet<Activity>()
    private val frameCounters = HashMap<Activity, FrameCounter>()

    @Synchronized
    fun config(config: ConfigResponse) {
        chosen = config.monitoringChosen
        if (started) {
            mainHandler.post { guarded { countFrames() } }
            return
        }
        started = true
        // Below API 24 the process start is unknown, so the SDK's own start stands in for it and a cold start reads shorter.
        processStart = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) Process.getStartElapsedRealtime() else SystemClock.elapsedRealtime()
        SessionManager.application!!.registerActivityLifecycleCallbacks(this)
        GlobalScope.launch(SessionManager.threadContext) {
            guarded {
                // A process the system started for a receiver, a service or a job is not the foreground UI.
                val state = ActivityManager.RunningAppProcessInfo()
                ActivityManager.getMyMemoryState(state)
                startedByPerson = state.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
            }
        }
    }

    // A start past the limit is one the system made with nobody waiting, so it is not sent.
    fun startVital(launch: Boolean, processStart: Long, frontSince: Long, now: Long): Pair<VitalName, Long>? {
        if (launch && now - processStart <= MAX_START) return VitalName.ColdStart to now - processStart
        if (now - frontSince <= MAX_START) return VitalName.WarmStart to now - frontSince
        return null
    }

    // From API 29 this is the first step of creation; below it onActivityCreated, inside the activity's onCreate, is the earliest call.
    override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) = onActivityCreated(activity, savedInstanceState)

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = guarded {
        if (!loading.containsKey(activity)) loading[activity] = SystemClock.elapsedRealtime()
    }

    override fun onActivityStarted(activity: Activity) = guarded {
        visible.add(activity)
        if (!inBackground) return@guarded
        inBackground = false
        frontSince = loading[activity] ?: SystemClock.elapsedRealtime()
    }

    override fun onActivityResumed(activity: Activity) = guarded {
        resumed.add(activity)
        if (chosen == false) return@guarded
        countFrames()
        if (frontSince == null && !loading.containsKey(activity)) return@guarded
        // peekDecorView, as getDecorView would lock the window's features for an activity that has not set its content yet.
        val decor = activity.window?.peekDecorView() ?: return@guarded
        val firstFrame = FirstFrame(activity, decor)
        // Before API 26 a draw listener added to a view that is not attached yet is lost.
        if (decor.isAttachedToWindow) decor.viewTreeObserver.addOnDrawListener(firstFrame) else decor.addOnAttachStateChangeListener(firstFrame)
    }

    override fun onActivityPaused(activity: Activity) = guarded {
        if (!resumed.remove(activity)) {
            // It was in front before the SDK started: the app is not coming to the front, and its launch was not seen.
            inBackground = false
            launching = false
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return@guarded
        val counter = frameCounters.remove(activity) ?: return@guarded
        val frames = synchronized(counter) { if (counter.total == 0) null else VitalEvent(VitalName.Frames, counter.total.toDouble(), counter.slow, counter.frozen) }
        if (frames != null) push(frames)
        activity.window.removeOnFrameMetricsAvailableListener(counter)
    }

    override fun onActivityStopped(activity: Activity) = guarded {
        loading.remove(activity)
        visible.remove(activity)
        // A rotation stops the only activity for a moment, and the app did not leave the front.
        if (visible.isNotEmpty() || activity.isChangingConfigurations) return@guarded
        inBackground = true
        launching = false
    }

    override fun onActivityDestroyed(activity: Activity) = guarded {
        loading.remove(activity)
    }

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

    fun firstFrame(activity: Activity) {
        val now = SystemClock.elapsedRealtime()
        val created = loading.remove(activity)
        val start = frontSince?.let { startVital(launching && startedByPerson, processStart, it, now) }
        frontSince = null
        if (chosen == false) return
        if (start != null) push(VitalEvent(start.first, start.second.toDouble()))
        if (created != null) push(VitalEvent(VitalName.ScreenLoad, (now - created).toDouble()))
    }

    // Frames are the only vital with a cost while the app runs, so they are counted only once an answer said this device is chosen.
    private fun countFrames() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        if (chosen != true) {
            frameCounters.forEach { (activity, counter) -> activity.window.removeOnFrameMetricsAvailableListener(counter) }
            frameCounters.clear()
            return
        }
        for (activity in resumed) {
            if (frameCounters.containsKey(activity)) continue
            val window = activity.window
            if (window?.peekDecorView() == null) continue
            @Suppress("DEPRECATION") // Context.getDisplay() only exists from API 30.
            val counter = FrameCounter((1_000_000_000 / activity.windowManager.defaultDisplay.refreshRate).toLong())
            frameCounters[activity] = counter
            window.addOnFrameMetricsAvailableListener(counter, frameHandler)
        }
    }

    private fun push(vital: VitalEvent) {
        InnerLog.v(TAG, "added vital event: $vital")
        LogManager.push(vital)
    }

    // The SDK must never break the app it reports on, whatever a callback runs into.
    private inline fun guarded(block: () -> Unit) {
        try {
            block()
        }
        catch (t: Throwable) {
            InnerLog.e(TAG, "vital capture failed", t)
        }
    }

    private class FirstFrame(private val activity: Activity, private val decor: View) : ViewTreeObserver.OnDrawListener, View.OnAttachStateChangeListener, Runnable {
        override fun onViewAttachedToWindow(view: View) = guarded {
            decor.removeOnAttachStateChangeListener(this)
            decor.viewTreeObserver.addOnDrawListener(this)
        }

        override fun onViewDetachedFromWindow(view: View) {}

        // Called before the frame is drawn, and a draw listener can't be removed from here; the frame is done when this pass ends.
        override fun onDraw() = guarded {
            mainHandler.postAtFrontOfQueue(this)
        }

        override fun run() = guarded {
            if (decor.viewTreeObserver.isAlive) decor.viewTreeObserver.removeOnDrawListener(this)
            firstFrame(activity)
        }
    }

    @RequiresApi(Build.VERSION_CODES.N)
    class FrameCounter(private val frameTime: Long) : Window.OnFrameMetricsAvailableListener {
        var total = 0
            private set
        var slow = 0
            private set
        var frozen = 0
            private set

        // Runs on the frames thread for every frame the window draws: counter math only, nothing allocated.
        override fun onFrameMetricsAvailable(window: Window, frameMetrics: FrameMetrics, dropCountSinceLastInvocation: Int) {
            try {
                add(frameMetrics.getMetric(FrameMetrics.TOTAL_DURATION), frameMetrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L)
            }
            catch (t: Throwable) {
                InnerLog.e(TAG, "frame count failed", t)
            }
        }

        @Synchronized
        fun add(duration: Long, firstDraw: Boolean) {
            val isFrozen = duration > FROZEN_FRAME
            total++
            if (isFrozen) frozen++
            // The first draw of a window is expected to be slow, so it only counts when it froze.
            if (isFrozen || (!firstDraw && duration > frameTime)) slow++
        }
    }
}
