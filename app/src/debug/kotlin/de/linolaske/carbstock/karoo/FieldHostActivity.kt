package de.linolaske.carbstock.karoo

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/** Debug builds only: a stand-in for a ride page with one field, so that the field can be tapped in the emulator. */
class FieldHostActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK) }
        page.addView(TextView(this).apply {
            text = "24,8 km/h\n\nFahrtseite (Nachbildung)"
            setTextColor(Color.WHITE)
            textSize = 28f
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, dp(150)))
        page.addView(fieldView(this, preview = false).apply(this, page), LinearLayout.LayoutParams(-1, dp(100)))
        setContentView(page)
    }
}
