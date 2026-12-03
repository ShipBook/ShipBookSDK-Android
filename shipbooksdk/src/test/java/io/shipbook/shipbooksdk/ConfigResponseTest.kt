package io.shipbook.shipbooksdk

import io.shipbook.shipbooksdk.Models.ConfigResponse
import io.shipbook.shipbooksdk.Models.Severity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConfigResponseTest {
    private fun config(extra: String = "") = ConfigResponse.create(JSONObject("""
        {
          "appenders": [{ "type": "SBCloudAppender", "name": "cloud", "config": { "maxTime": 5, "flushSeverity": "Warning" } }],
          "loggers": [{ "name": "", "severity": "Verbose", "appenderRef": "cloud" }]
          $extra
        }"""))

    @Test
    fun chosenIsWhatTheAnswerSaid() {
        assertEquals(true, config(""", "monitoring": { "chosen": true, "rate": 0.25 }""").monitoringChosen)
        assertEquals(false, config(""", "monitoring": { "chosen": false }""").monitoringChosen)
    }

    @Test
    fun anAnswerThatDoesNotSayLeavesChosenUnknown() {
        listOf(
            "",
            """, "monitoring": {}""",
            """, "monitoring": { "rate": 0.5 }""",
            """, "monitoring": { "chosen": null }""",
            """, "monitoring": { "chosen": "true" }""",
            """, "monitoring": { "chosen": 1 }""",
            """, "monitoring": true"""
        ).forEach {
            assertNull(it, config(it).monitoringChosen)
        }
    }

    @Test
    fun keysTheSdkDoesNotKnowAreIgnored() {
        val config = config(""",
            "events": { "screen": "on", "activity": "closed", "later": "paused" },
            "monitoring": { "chosen": true, "rate": 0.25, "later": { "a": [1, 2] } },
            "somethingNew": [{ "b": 1 }]""")

        assertEquals(true, config.monitoringChosen)
        assertEquals(listOf("cloud"), config.appenders.map { it.name })
        assertEquals(5, config.appenders[0].config!!["maxTime"])
        assertEquals(listOf(Severity.Verbose), config.loggers.map { it.severity })
        assertEquals(false, config.eventLoggingDisabled)
    }

    @Test
    fun theSavedConfigKeepsTheLastAnswer() {
        listOf(""", "monitoring": { "chosen": true }""", """, "monitoring": { "chosen": false }""", "").forEach {
            val config = config(it)
            val saved = ConfigResponse.create(JSONObject(config.toJson().toString()))

            assertEquals(it, config.monitoringChosen, saved.monitoringChosen)
            assertEquals(it, config, saved)
        }
    }
}
