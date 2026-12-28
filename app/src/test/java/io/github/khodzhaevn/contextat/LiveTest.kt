package io.github.khodzhaevn.contextat

import io.github.khodzhaevn.contextat.core.LiveText
import io.github.khodzhaevn.contextat.core.LiveText.Empty
import io.github.khodzhaevn.contextat.core.LiveText.Line
import io.github.khodzhaevn.contextat.core.LiveText.Same
import io.github.khodzhaevn.contextat.core.LiveText.Typing
import io.github.khodzhaevn.contextat.core.Zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTest {
    @Test fun lineIsTranslatedOnce() {
        val t = LiveText()
        assertEquals(Empty, t.read(""))
        assertEquals(Line("The ghost disappeared."), t.read("The ghost disappeared."))
        assertEquals(Same, t.read("The ghost disappeared."))
        assertEquals(Same, t.read("The gh0st disappeared"))              // шум распознавания
        assertEquals(Same, t.still())
        assertEquals(Empty, t.read(" "))                                 // надпись ушла
        assertEquals(Same, t.read("The ghost disappeared."))             // и вернулась
        assertEquals(Line("Where is it?"), t.read("Where is it?"))
    }

    @Test fun typedLineWaits() {
        val t = LiveText()
        assertEquals(Line("You"), t.read("You"))
        assertEquals(Typing("You can"), t.read("You can"))
        assertEquals(Typing("You can not pass"), t.read("You can not pass"))
        assertEquals(Line("You can not pass"), t.still())                // картинка замерла
        assertEquals(Same, t.still())
        t.reset()
        t.read("Hello"); t.read("Hello there")
        assertEquals(Line("Hello there"), t.read("Hello there"))         // допечаталась, а фон движется
    }

    @Test fun zones() {
        val z = Zone(0.1f, 0.7f, 0.9f, 0.85f)
        assertEquals(z, Zone.decode(z.encode())); assertNull(Zone.decode("")); assertNull(Zone.decode("0.5,0.5,0.5,0.6")); assertNull(Zone.decode("мусор"))
        val tall = Zone.of(0.9f, 0.1f, 0.1f, 1.4f)
        assertEquals(0.1f, tall.left); assertEquals(Zone.MAX_HEIGHT, tall.bottom - tall.top, 1e-4f)
        assertTrue(Zone.of(0f, 0.95f, 1f, 0f).let { it.bottom == 0.95f && it.bottom - it.top <= Zone.MAX_HEIGHT + 1e-4f })
    }

    /** Панель никогда не заходит на область и не вылезает за экран — где бы её ни поставили. */
    @Test fun panelStaysOutsideZone() {
        for (screen in listOf(1080, 2400)) for (top in 0..95 step 5) for (tall in listOf(3, 10, 25, 40, 62)) {
            val a = screen * top / 100; val b = minOf(screen, a + screen * tall / 100)
            for (h in listOf(90, 260, 700, 3000)) for (side in listOf(null, true, false)) for (edge in listOf(-1, 0, a, b, screen / 2, screen)) {
                val p = Zone.place(screen, a, b, h, 16, 20, side, edge); val where = "экран $screen, область $a–$b, высота $h, сторона $side, край $edge → $p"
                assertTrue(where, if (p.above) p.top + p.height <= a else p.top >= b)
                assertTrue(where, p.top >= 0 && p.top + p.height <= screen && p.height >= minOf(h, screen / 7))
            }
        }
        // обычный случай: субтитры внизу — панель над ними, вплотную
        assertEquals(Zone.Place(true, 1700 - 16 - 260, 260), Zone.place(2400, 1700, 2000, 260, 16, 20, null))
        assertEquals(Zone.Place(false, 516, 260), Zone.place(2400, 200, 500, 260, 16, 20, null))
    }
}
