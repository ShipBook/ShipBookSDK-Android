package io.shipbook.shipbooksdk.Models

import org.json.JSONObject
import java.util.*

internal enum class VitalName(val wireName: String) {
    ColdStart("coldStart"),
    WarmStart("warmStart"),
    ScreenLoad("screenLoad"),
    Frames("frames")
}

// value is milliseconds, or for frames how many were drawn, with slow and frozen saying how many of those.
internal data class VitalEvent(val name: VitalName,
                               val value: Double,
                               val slow: Int? = null,
                               val frozen: Int? = null,
                               //for base class
                               override var orderId: Int = 0,
                               override val time: Date = Date(),
                               override val threadInfo: ThreadInfo = ThreadInfo()) : BaseEvent("vitalEvent") {

    companion object {
        fun create(json: JSONObject,
                   orderId: Int,
                   time: Date,
                   threadInfo: ThreadInfo): VitalEvent {
            val wireName = json.getString("name")
            val name = VitalName.values().first { it.wireName == wireName }
            val value = json.getDouble("value")
            val slow = if (json.has("slow")) json.getInt("slow") else null
            val frozen = if (json.has("frozen")) json.getInt("frozen") else null
            return VitalEvent(name, value, slow, frozen, orderId, time, threadInfo)
        }
    }
    init {
        orderId = incrementOrderId(orderId)
    }

    override fun toJson(): JSONObject {
        val json = super.toJson()
        json.put("name", name.wireName)
        json.put("value", value)
        json.put("slow", slow)
        json.put("frozen", frozen)
        return json
    }
}
