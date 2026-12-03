package io.shipbook.shipbooksdk

import io.shipbook.shipbooksdk.Models.BaseLog
import io.shipbook.shipbooksdk.Models.VitalEvent
import io.shipbook.shipbooksdk.Models.VitalName
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.util.Date

class VitalEventTest {
    private val time = Date(1_800_000_000_000L)
    private val thread = BaseLog.ThreadInfo("main", 1, true)

    @Test
    fun aTimedVitalIsARowWithItsNameAndMilliseconds() {
        val json = JSONObject(VitalEvent(VitalName.ColdStart, 812.5, orderId = 7, time = time, threadInfo = thread).toJson().toString())

        assertEquals("vitalEvent", json.getString("type"))
        assertEquals("coldStart", json.getString("name"))
        assertEquals(812.5, json.getDouble("value"), 0.0)
        assertFalse(json.has("slow"))
        assertFalse(json.has("frozen"))
        assertEquals(7, json.getInt("orderId"))
        assertEquals(setOf("type", "orderId", "time", "threadInfo", "name", "value"), json.keys().asSequence().toSet())
    }

    @Test
    fun aFramesRowSaysHowManyWereSlowAndFrozen() {
        val json = JSONObject(VitalEvent(VitalName.Frames, 1800.0, 30, 2, 8, time, thread).toJson().toString())

        assertEquals("frames", json.getString("name"))
        assertEquals(1800, json.getInt("value"))
        assertEquals(30, json.getInt("slow"))
        assertEquals(2, json.getInt("frozen"))
    }

    @Test
    fun theNamesAreTheOnesTheServerKnows() {
        assertEquals(listOf("coldStart", "warmStart", "screenLoad", "frames"), VitalName.values().map { it.wireName })
    }

    @Test
    fun aRowSavedToTheFileIsReadBackAsItWas() {
        listOf(
            VitalEvent(VitalName.WarmStart, 240.0, orderId = 3, time = time, threadInfo = thread),
            VitalEvent(VitalName.ScreenLoad, 95.0, orderId = 4, time = time, threadInfo = thread),
            VitalEvent(VitalName.Frames, 1800.0, 30, 0, 5, time, thread)
        ).forEach {
            assertEquals(it, BaseLog.create(JSONObject(it.toJson().toString())))
        }
    }
}
