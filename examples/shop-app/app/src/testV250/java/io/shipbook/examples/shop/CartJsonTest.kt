package io.shipbook.examples.shop

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CartJsonTest {
    @Test
    fun freshInstallReadsItsOwnCart() {
        val items = listOf(CartItem("Running shoes", "$89.00", 1))
        assertEquals(items, CartJson.decode(CartJson.encode(items, "2.5.0")))
    }

    @Test
    fun cartSavedBefore250CannotBeRead() {
        val error = assertThrows(JSONException::class.java) {
            CartJson.decode("""{"savedBy":"2.4.0","items":[{"name":"Running shoes","price":"${"$"}89.00","qty":1}]}""")
        }
        assertEquals(true, error.message!!.contains("quantity"))
    }
}
