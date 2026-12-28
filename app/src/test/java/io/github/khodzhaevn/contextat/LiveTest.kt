package io.github.khodzhaevn.contextat

import io.github.khodzhaevn.contextat.core.LiveLine
import io.github.khodzhaevn.contextat.core.LiveLines
import io.github.khodzhaevn.contextat.core.LiveText
import io.github.khodzhaevn.contextat.core.LiveText.Empty
import io.github.khodzhaevn.contextat.core.LiveText.Fixed
import io.github.khodzhaevn.contextat.core.LiveText.Line
import io.github.khodzhaevn.contextat.core.LiveText.Read
import io.github.khodzhaevn.contextat.core.LiveText.Same
import io.github.khodzhaevn.contextat.core.LiveText.Typing
import io.github.khodzhaevn.contextat.core.Spot
import io.github.khodzhaevn.contextat.core.Zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTest {
    private fun LiveText.see(t: String, sure: Float = 1f) = read(Read(t, sure))

    @Test fun movingPictureNeedsTwoReads() {
        val t = LiveText()
        assertEquals(Same, t.see("The ghost disappeared behind the wall."))
        assertEquals(Line("The ghost disappeared behind the wall."), t.see("The gh0st disappeared behind the wall.", 0.6f))    // показан уверенный вариант
        assertEquals(Same, t.see("The ghost disappeared behind the wa11."))                                  // шум — та же фраза
        assertEquals(Same, t.see("lIl oe"))                                                                 // мелькнуло и пропало
        assertEquals(Same, t.see("The ghost disappeared behind the wall."))
        assertEquals(Same, t.see("Where is it?")); assertEquals(Line("Where is it?"), t.see("Where is it?"))
    }

    @Test fun stillPictureIsTrustedAtOnce() {
        val t = LiveText()
        t.see("Welcome to the dungeon."); assertEquals(Line("Welcome to the dungeon."), t.still()); assertEquals(Same, t.still())
    }

    @Test fun oneEmptyFrameIsNotTheEnd() {
        val t = LiveText(); t.see("Run!"); t.still()
        assertEquals(Same, t.see("")); assertEquals(Same, t.see("Run!"))
        assertEquals(Same, t.see(" ")); assertEquals(Empty, t.see("")); assertEquals(Same, t.see("Run!"))      // надпись вернулась — перевод уже есть
    }

    @Test fun flickerBetweenTwoReadingsStillShows() {
        val t = LiveText()
        val seen = listOf("He took the old map and ran", "Hc took fhe olb rnap anb nan", "He took the old map and ran").map { t.see(it) }
        assertEquals(Line("He took the old map and ran"), seen.last())
    }

    @Test fun typedLineWaits() {
        val t = LiveText()
        assertEquals(Same, t.see("You")); assertEquals(Typing("You can"), t.see("You can")); assertEquals(Typing("You can not pass"), t.see("You can not pass"))
        assertEquals(Line("You can not pass"), t.still())                       // картинка замерла
        t.reset(); t.see("Hello"); t.see("Hello there")
        assertEquals(Line("Hello there"), t.see("Hello there"))                 // допечаталась, а фон движется
        // последнее слово допечаталось уже после показа
        t.reset(); t.see("She found the abandoned lighthou"); t.still(); t.see("She found the abandoned lighthouse")
        assertEquals(Fixed("She found the abandoned lighthouse"), t.still())
    }

    @Test fun oftenReadVariantWins() {
        val t = LiveText(); t.see("The castie is on the hill"); t.still()
        assertEquals(Same, t.see("The castle is on the hill")); assertEquals(Same, t.see("The castle is on the hill"))
        assertEquals(Fixed("The castle is on the hill"), t.see("The castle is on the hill")); assertEquals("The castle is on the hill", t.shown)
        assertEquals(Same, t.see("The castie is on the hill"))
    }

    private val words = "she gave up looking for the abandoned lighthouse where are you going i am here press start wander run".split(' ').toSet()
    private fun join(vararg l: LiveLine) = LiveLines.join(l.toList()) { it.lowercase() in words }.text

    /** Вариант, прочитанный хуже, не вытесняет верный, сколько бы раз он ни встретился. */
    @Test fun worseVariantNeverWins() {
        val t = LiveText(); t.see("What are you waiting for?", 0.97f); t.still()
        repeat(6) { assertEquals(Same, t.see("What are you waiting f for?", 0.90f)) }
        assertEquals("What are you waiting for?", t.shown)
    }

    /** Распознавание потеряло строку: на панели остаётся целая фраза. Осталась надолго — значит, так и есть. */
    @Test fun lostLineIsNotNewPhrase() {
        val t = LiveText(); t.see("I told you not to open that door."); t.still()
        repeat(3) { assertEquals(Same, t.see("open that door.")) }
        assertEquals(Same, t.see("I told you not to open that door.")); assertEquals("I told you not to open that door.", t.shown)
        val seen = (1..5).map { t.see("open that door.") }
        assertEquals(1, seen.count { it == Line("open that door.") })
        t.see("I told you not to open that door."); t.see("I told you not to open that door.")
        t.see("open that door."); assertEquals(Line("open that door."), t.still())          // картинка замерла — верим сразу
    }

    @Test fun linesBecomeOnePhrase() {
        assertEquals("She gave up looking for the abandoned lighthouse.", join(LiveLine("the abandoned lighthouse.", 100, 60, 700, 100), LiveLine("She gave up looking for", 120, 10, 680, 50)))
        assertEquals("Where are you going?\nI am here.", join(LiveLine("Where are you going?", 0, 0, 400, 40), LiveLine("I am here.", 0, 50, 300, 90)))
        assertEquals("- Where are you?\n- here", join(LiveLine("- Where are you?", 0, 0, 400, 40), LiveLine("- here", 0, 50, 300, 90)))
        assertEquals("She gave up", join(LiveLine("gave up", 210, 12, 400, 50), LiveLine("She", 100, 10, 190, 50)))       // одна строка двумя кусками
        assertEquals("you wander", join(LiveLine("you wan-", 0, 0, 200, 40), LiveLine("der", 0, 50, 80, 90)))
    }

    @Test fun backgroundIsNotText() {
        val line = LiveLine("Where are you going?", 0, 100, 400, 140)
        assertEquals("Where are you going?", join(line, LiveLine("lIl oe", 0, 0, 60, 30, 0.5f), LiveLine("xx7 WVn", 0, 60, 90, 95, 0.2f)))
        assertEquals("Where are you going?", join(line, LiveLine("PRESS START", 500, 10, 560, 22)))                  // мелкая подпись рядом
        assertEquals("", join(LiveLine("lIl oe", 0, 0, 60, 30, 0.5f))); assertEquals("", join())
        assertEquals("Mordecai!", join(LiveLine("Mordecai!", 0, 0, 200, 40, 0.95f)))                                  // имя, прочитанное уверенно
    }

    /** Вывеска на фоне: стоит поодаль от блока субтитров. */
    @Test fun signsAreNotSubtitles() {
        val up = LiveLine("She gave up looking for", 200, 100, 700, 140); val down = LiveLine("the abandoned lighthouse.", 180, 150, 720, 190)
        val whole = "She gave up looking for the abandoned lighthouse."
        assertEquals(whole, join(up, down))
        assertEquals(whole, join(up, down, LiveLine("Where", 10, 105, 90, 145)))             // слева на той же высоте
        assertEquals(whole, join(up, down, LiveLine("here", 820, 150, 900, 190)))            // справа
        assertEquals(whole, join(up, down, LiveLine("going", 400, 10, 500, 50)))             // выше, через строку
        assertEquals("Where\nare you?".replace("\n", " "), join(LiveLine("Where", 0, 0, 100, 40), LiveLine("are you?", 0, 50, 150, 90)))   // короткая строка рядом — часть фразы
    }

    @Test fun zones() {
        val z = Zone(0.1f, 0.7f, 0.9f, 0.85f)
        assertEquals(z, Zone.decode(z.encode())); assertNull(Zone.decode("")); assertNull(Zone.decode("0.5,0.5,0.5,0.6")); assertNull(Zone.decode("мусор"))
        val tall = Zone.of(0.9f, 0.1f, 0.1f, 1.4f)
        assertEquals(0.1f, tall.left); assertEquals(Zone.MAX_HEIGHT, tall.bottom - tall.top, 1e-4f)
        assertTrue(Zone.of(0f, 0.95f, 1f, 0f).let { it.bottom == 0.95f && it.bottom - it.top <= Zone.MAX_HEIGHT + 1e-4f })
    }

    /** Где бы панель ни отпустили и как бы ни выросла фраза: область не закрыта, панель на экране. */
    @Test fun panelStaysOutsideZone() {
        for (screen in listOf(1080, 2400)) for (top in 1..95 step 5) for (tall in listOf(3, 10, 25, 40, 62)) for (beside in listOf(false, true)) {
            val a = screen * top / 100; val b = minOf(screen - 8, a + screen * tall / 100); if (b <= a) continue
            for (h in listOf(90, 260, 700)) for (at in -100..screen + 100 step screen / 9) {
                val s = Spot.drop(screen, a, b, beside, at, h, 16, 20)
                for (grown in listOf(h, 60, h * 2, 3000)) {
                    val (y, height) = s.fit(screen, a, b, beside, grown, 16, 20); val where = "экран $screen, область $a–$b, сбоку $beside, отпустили $at×$h → $s, выросла до $grown → $y×$height"
                    assertTrue(where, beside || y + height <= a - 16 || y >= b + 16)
                    assertTrue(where, y >= 0 && y + height <= screen && height >= minOf(grown, screen / 8))
                }
            }
        }
    }

    @Test fun panelStaysWhereItWasDropped() {
        val s = Spot.drop(2400, 1800, 2000, false, 400, 260, 16, 20)
        assertEquals(400 to 260, s.fit(2400, 1800, 2000, false, 260, 16, 20)); assertEquals(260 to 400, s.fit(2400, 1800, 2000, false, 400, 16, 20))      // растёт вверх, от области
        assertEquals(Spot(true, 1784), Spot.drop(2400, 1800, 2000, false, 1650, 260, 16, 20))                       // накрыла край — отъехала
        assertEquals(1700 to 260, Spot.drop(2400, 1800, 2000, true, 1700, 260, 16, 20).fit(2400, 1800, 2000, true, 260, 16, 20))     // сбоку можно и вровень
        assertEquals(Spot(true, 1684), Spot.near(2400, 1700, 2000, 260, 16, 20)); assertEquals(Spot(false, 516), Spot.near(2400, 200, 500, 260, 16, 20))
    }
}
