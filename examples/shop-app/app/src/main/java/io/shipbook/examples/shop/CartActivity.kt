package io.shipbook.examples.shop

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class CartActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_cart)
        val items = Cart(this).items()
        val list = findViewById<LinearLayout>(R.id.cart)
        items.forEach { item ->
            val row = layoutInflater.inflate(R.layout.item_order, list, false)
            row.findViewById<TextView>(R.id.title).text = item.name
            row.findViewById<TextView>(R.id.items).text = getString(R.string.quantity, item.quantity)
            row.findViewById<TextView>(R.id.total).text = item.price
            list.addView(row)
        }
        findViewById<View>(R.id.empty).visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }
}
