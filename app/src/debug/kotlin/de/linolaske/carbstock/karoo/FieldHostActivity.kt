package de.linolaske.carbstock.karoo

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import carbstock.core.Field

/**
 * Debug builds only: a stand-in for a ride page in the emulator. It hosts data fields the way the Karoo does, with their
 * size in pixels, two beside each other when they are half the screen wide.
 */
class FieldHostActivity : Activity() {
    private val shown = mutableListOf<ShownField>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as App
        val page = FrameLayout(this).apply { setBackgroundColor(Color.GRAY) }
        setContentView(page)
        var x = 0
        var y = 0
        var row = 0
        for (spec in (intent.getStringExtra("fields") ?: "next:478x190").split(',')) {
            val (name, size) = spec.split(':')
            val (width, height) = size.split('x').map(String::toInt)
            val field = Field.entries.first { it.typeId == name }
            if (x + width > 480) {
                x = 0
                y += row + 2
                row = 0
            }
            val cell = FrameLayout(this)
            page.addView(cell, FrameLayout.LayoutParams(width, height).apply { leftMargin = x; topMargin = y })
            shown += app.fuel.show(field, width, height) {
                cell.removeAllViews()
                cell.addView(fieldView(this, it, width, height).apply(this, cell), FrameLayout.LayoutParams(width, height))
            }
            x += width + 2
            row = maxOf(row, height)
        }
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN
    }

    override fun onDestroy() {
        super.onDestroy()
        shown.forEach((application as App).fuel::hide)
    }
}
