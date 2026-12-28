package net.wzmn.wrappli.manager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemedIconTest {
    private val n = 216
    private val black = 0xff000000.toInt()
    private val purple = 0xff6040c0.toInt()
    private val white = 0xffffffff.toInt()

    private fun icon(at: (Int, Int) -> Int) = IntArray(n * n) { at(it % n - n / 2, it / n - n / 2) }
    private fun ThemedIcon.Cut.at(x: Int, y: Int) = alpha[(y + n / 2) * n + x + n / 2]

    @Test fun aSignInsideTheLogoIsAWeakerShade() {
        val c = ThemedIcon.cutOut(icon { x, y -> if (x * x + y * y < 14 * 14) white else if (x in -40..40 && y in -40..40) purple else black }, n)!!
        assertTrue(c.clear)
        assertEquals(255, c.at(30, 0))
        assertTrue(c.at(0, 0) in 40..120)
        assertEquals(0, c.at(60, 0))
    }

    @Test fun theIconsOwnColorsAreKeptInTheirPlaces() {
        val c = ThemedIcon.cutOut(icon { x, y -> if (x * x + y * y < 10 * 10) black else if (x in -40..40 && y in -40..40) white else purple }, n)!!
        assertEquals(purple, c.plate)
        assertEquals(white, c.ink)
    }

    @Test fun withNoShadesTheSignIsCutOut() {
        val c = ThemedIcon.cutOut(icon { x, y -> if (x * x + y * y < 14 * 14) white else if (x in -40..40 && y in -40..40) purple else black }, n, flat = true)!!
        assertEquals(255, c.at(30, 0))
        assertEquals(0, c.at(0, 0))
    }

    @Test fun aLightPartOnTheLogosEdgeIsAWeakerShade() {
        val c = ThemedIcon.cutOut(icon { x, y -> if (x in 41..60 && y in -15..15) white else if (x in -40..40 && y in -40..40) purple else black }, n)!!
        assertEquals(255, c.at(0, 0))
        assertTrue(c.at(50, 0) in 40..120)
    }

    @Test fun anIconWithNoLogoHasNoShapeAndAFullOneNoClearShape() {
        assertNull(ThemedIcon.cutOut(icon { _, _ -> purple }, n))
        assertFalse(ThemedIcon.cutOut(icon { x, y -> if (x * x + y * y < 64 * 64) white else purple }, n)!!.clear)
    }

    @Test fun aLogoOfManyColorsIsNotClear() {
        val reds = intArrayOf(0xffe03030.toInt(), 0xff30a040.toInt(), 0xfff0c020.toInt(), 0xff3060e0.toInt())
        assertFalse(ThemedIcon.cutOut(icon { x, y -> if (x in -35..35 && y in -35..35) reds[(if (x > 0) 1 else 0) + (if (y > 0) 2 else 0)] else white }, n)!!.clear)
    }

    @Test fun aRoundedPlateOnNothingIsTheBackground() {
        val c = ThemedIcon.cutOut(icon { x, y -> if (x * x + y * y < 15 * 15) white else if (x in -60..60 && y in -60..60) purple else 0 }, n)!!
        assertEquals(255, c.at(0, 0))
        assertEquals(0, c.at(40, 0))
        assertEquals(0, c.at(100, 100))
    }
}
