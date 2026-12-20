package io.shipbook.examples.shop

import org.junit.Assert.assertEquals
import org.junit.Test

class CartJsonTest {
    private val items = listOf(CartItem("Running shoes", "$89.00", 1))

    @Test
    fun readsItsOwnCart() {
        assertEquals(items, CartJson.decode(CartJson.encode(items, "2.4.0")))
    }

    @Test
    fun savesTheQuantityAsQty() {
        assertEquals(items, CartJson.decode("""{"savedBy":"2.4.0","items":[{"name":"Running shoes","price":"${"$"}89.00","qty":1}]}"""))
    }
}
