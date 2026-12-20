package io.shipbook.examples.shop

import org.json.JSONArray
import org.json.JSONObject

object CartJson {
    fun encode(items: List<CartItem>, appVersion: String): String {
        val array = JSONArray()
        items.forEach {
            array.put(JSONObject().put("name", it.name).put("price", it.price).put("quantity", it.quantity))
        }
        return JSONObject().put("savedBy", appVersion).put("items", array).toString()
    }

    fun decode(json: String): List<CartItem> {
        val array = JSONObject(json).getJSONArray("items")
        return List(array.length()) { i ->
            val item = array.getJSONObject(i)
            CartItem(item.getString("name"), item.getString("price"), item.getInt("quantity"))
        }
    }
}
