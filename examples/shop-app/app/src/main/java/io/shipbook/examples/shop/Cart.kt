package io.shipbook.examples.shop

import android.content.Context
import io.shipbook.shipbooksdk.Log
import org.json.JSONException

data class CartItem(val name: String, val price: String, val quantity: Int)

class Cart(context: Context) {
    private val prefs = context.getSharedPreferences("cart", Context.MODE_PRIVATE)

    fun items(): List<CartItem> {
        val json = prefs.getString(KEY, null) ?: return emptyList()
        Log.i(TAG, "Saved cart: $json")
        return try {
            CartJson.decode(json)
        } catch (e: JSONException) {
            Log.e(TAG, "Could not read the saved cart", e)
            emptyList()
        }
    }

    fun add(order: Order) {
        val items = items()
        val inCart = items.find { it.name == order.items }
        val updated = if (inCart == null) items + CartItem(order.items, order.total, 1)
            else items.map { if (it == inCart) it.copy(quantity = it.quantity + 1) else it }
        prefs.edit().putString(KEY, CartJson.encode(updated, BuildConfig.VERSION_NAME)).apply()
        Log.i(TAG, "Added ${order.items} to the cart")
    }

    companion object {
        private const val TAG = "Cart"
        private const val KEY = "items"
    }
}
