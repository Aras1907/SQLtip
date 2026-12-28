package com.sqltip.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.sqltip.app.ui.Accents
import org.junit.Assert.assertTrue
import org.junit.Test

/** WCAG AA for every chapter colour: text on it, and it as text on its tint and on the page. */
class PaletteTest {
    private fun contrast(a: Color, b: Color): Float {
        val (high, low) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (high + 0.05f) / (low + 0.05f)
    }

    @Test fun chapterColoursAreReadable() {
        for (dark in listOf(false, true)) {
            val page = Color(if (dark) 0xFF0E1614 else 0xFFF7FAF9)
            val card = Color(if (dark) 0xFF17221F else 0xFFFFFFFF)
            val text = Color(if (dark) 0xFFE2E9E6 else 0xFF15201D)
            for (name in Accents.names) {
                val a = Accents.of(name, dark)
                val where = "$name ${if (dark) "dark" else "light"}"
                assertTrue("$where on fill", contrast(a.fill, a.on) >= 4.5f)
                assertTrue("$where on page", contrast(a.fill, page) >= 4.5f)
                assertTrue("$where on card", contrast(a.fill, card) >= 4.5f)
                assertTrue("$where text on tint", contrast(text, a.soft) >= 4.5f)
            }
        }
    }
}
