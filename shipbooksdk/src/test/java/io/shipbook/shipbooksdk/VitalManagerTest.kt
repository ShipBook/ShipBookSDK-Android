package io.shipbook.shipbooksdk

import android.app.Activity
import android.app.Application
import io.shipbook.shipbooksdk.Appenders.BaseAppender
import io.shipbook.shipbooksdk.Appenders.Config
import io.shipbook.shipbooksdk.Models.BaseLog
import io.shipbook.shipbooksdk.Models.ConfigResponse
import io.shipbook.shipbooksdk.Models.VitalEvent
import io.shipbook.shipbooksdk.Models.VitalName
import io.shipbook.shipbooksdk.Networking.SessionManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VitalManagerTest {
    private class Screen : Activity() {
        var rotating = false
        override fun isChangingConfigurations() = rotating
    }

    private val ms = 1_000_000L
    private val frameTimeAt60Hz = 16_666_666L
    private val frameTimeAt120Hz = 8_333_333L

    private fun counted(frameTime: Long, vararg frames: Pair<Long, Boolean>): List<Int> {
        val counter = VitalManager.FrameCounter(frameTime)
        frames.forEach { counter.add(it.first, it.second) }
        return listOf(counter.total, counter.slow, counter.frozen)
    }

    @Test
    fun theLaunchThatStartedTheProcessIsAColdStartFromProcessStart() {
        assertEquals(VitalName.ColdStart to 812L, VitalManager.startVital(true, 1_000, 1_300, 1_812))
    }

    @Test
    fun aColdStartOfExactlySixtySecondsIsStillSent() {
        assertEquals(VitalName.ColdStart to 60_000L, VitalManager.startVital(true, 0, 59_000, 60_000))
    }

    @Test
    fun aProcessThatWaitedOverSixtySecondsForItsScreenIsAWarmStartFromTheScreen() {
        assertEquals(VitalName.WarmStart to 1_001L, VitalManager.startVital(true, 0, 59_000, 60_001))
        assertEquals(VitalName.WarmStart to 350L, VitalManager.startVital(true, 0, 600_000, 600_350))
    }

    @Test
    fun aStartThatIsNotTheLaunchIsAWarmStartFromComingToTheFront() {
        assertEquals(VitalName.WarmStart to 240L, VitalManager.startVital(false, 1_000, 5_000, 5_240))
        assertEquals(VitalName.WarmStart to 60_000L, VitalManager.startVital(false, 0, 1_000, 61_000))
    }

    @Test
    fun aStartOverSixtySecondsIsNotSent() {
        assertNull(VitalManager.startVital(false, 0, 1_000, 61_001))
        assertNull(VitalManager.startVital(true, 0, 100, 60_101))
    }

    @Test
    fun aFrameIsSlowPastTheFrameTimeAndFrozenPastSevenHundredMilliseconds() {
        val counts = counted(frameTimeAt60Hz,
            5 * ms to false,
            frameTimeAt60Hz to false,
            frameTimeAt60Hz + 1 to false,
            700 * ms to false,
            700 * ms + 1 to false)

        assertEquals(listOf(5, 3, 1), counts)
    }

    @Test
    fun theFrameTimeIsTheDisplaysNotAFixedSixteenMilliseconds() {
        assertEquals(listOf(1, 0, 0), counted(frameTimeAt60Hz, 10 * ms to false))
        assertEquals(listOf(1, 1, 0), counted(frameTimeAt120Hz, 10 * ms to false))
    }

    @Test
    fun aFirstDrawOnlyCountsAgainstTheScreenWhenItFroze() {
        assertEquals(listOf(1, 0, 0), counted(frameTimeAt60Hz, 300 * ms to true))
        assertEquals(listOf(1, 1, 1), counted(frameTimeAt60Hz, 900 * ms to true))
    }

    @Test
    fun aFrameWithNoDurationIsCountedAndNotSlow() {
        assertEquals(listOf(1, 0, 0), counted(frameTimeAt60Hz, -1L to false))
    }

    @Test
    fun aFrozenFrameIsAlwaysAlsoASlowOne() {
        assertEquals(listOf(1, 1, 1), counted(Long.MAX_VALUE, 900 * ms to false))
    }

    // VitalManager is the process's one manager, so its life from the launch on is walked in one test.
    @Test
    fun theVitalsOfAProcessFromItsLaunchOn() {
        val sent = mutableListOf<VitalName>()
        LogManager.appenders["test"] = object : BaseAppender("test", null) {
            override fun update(config: Config?) {}
            override fun push(log: BaseLog) { sent.add((log as VitalEvent).name) }
        }
        fun open(screen: Screen) {
            VitalManager.onActivityPreCreated(screen, null)
            VitalManager.onActivityCreated(screen, null)
            show(screen)
        }
        fun sentBy(what: () -> Unit): List<VitalName> {
            sent.clear()
            what()
            return sent.toList()
        }

        try {
            val home = Screen()
            assertEquals("the launch", listOf(VitalName.ColdStart, VitalName.ScreenLoad), sentBy { open(home); VitalManager.firstFrame(home) })

            val cart = Screen()
            assertEquals("the next screen", listOf(VitalName.ScreenLoad), sentBy {
                VitalManager.onActivityPaused(home)
                open(cart)
                VitalManager.firstFrame(cart)
                VitalManager.onActivityStopped(home)
            })

            val rotatedCart = Screen()
            assertEquals("a rotation is a new screen and not a return", listOf(VitalName.ScreenLoad), sentBy {
                cart.rotating = true
                hide(cart)
                VitalManager.onActivityDestroyed(cart)
                open(rotatedCart)
                VitalManager.firstFrame(rotatedCart)
            })

            assertEquals("back from the background", listOf(VitalName.WarmStart), sentBy {
                hide(rotatedCart)
                show(rotatedCart)
                VitalManager.firstFrame(rotatedCart)
            })

            val checkout = Screen()
            assertEquals("a screen left before it drew has no load", listOf(VitalName.WarmStart), sentBy {
                VitalManager.onActivityPaused(rotatedCart)
                open(checkout)
                hide(checkout)
                VitalManager.onActivityStopped(rotatedCart)
                show(checkout)
                VitalManager.firstFrame(checkout)
            })

            val shownBeforeTheSdk = Screen()
            val receipt = Screen()
            assertEquals("the app was in front before the SDK saw it, so nothing came to the front", listOf(VitalName.ScreenLoad), sentBy {
                hide(checkout)
                VitalManager.onActivityPaused(shownBeforeTheSdk)
                open(receipt)
                VitalManager.firstFrame(receipt)
                VitalManager.onActivityStopped(shownBeforeTheSdk)
            })

            SessionManager.application = Application()
            VitalManager.config(ConfigResponse(emptyList(), emptyList(), monitoringChosen = false))
            val profile = Screen()
            assertEquals("the last answer said this device is not chosen", emptyList<VitalName>(), sentBy {
                hide(receipt)
                show(receipt)
                VitalManager.firstFrame(receipt)
                VitalManager.onActivityPaused(receipt)
                open(profile)
                VitalManager.firstFrame(profile)
                VitalManager.onActivityStopped(receipt)
            })

            VitalManager.config(ConfigResponse(emptyList(), emptyList()))
            assertEquals("an answer that does not say is not a no", listOf(VitalName.WarmStart), sentBy {
                hide(profile)
                show(profile)
                VitalManager.firstFrame(profile)
            })
        }
        finally {
            runBlocking(SessionManager.threadContext) {}
            SessionManager.application = null
            LogManager.appenders.remove("test")
        }
    }

    private fun show(screen: Screen) {
        VitalManager.onActivityStarted(screen)
        VitalManager.onActivityResumed(screen)
    }

    private fun hide(screen: Screen) {
        VitalManager.onActivityPaused(screen)
        VitalManager.onActivityStopped(screen)
    }
}
