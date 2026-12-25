package org.un1box.android

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.abs

/**
 * The Home button follows the chosen case, on every drawn device. What can be checked without a screen is that the
 * well is the case's own colour, that the glyph still reads against it, and that the metal ring closes without a
 * seam -- the rest is the drawing.
 */
class HomeOrnamentTest {
    private val cases get() = CaseColour.entries.filter { it != CaseColour.ORIGINAL }

    private val skins get() = listOf(DeviceSkin.ipodTouch2, DeviceSkin.ipodTouch4, DeviceSkin.iphone2g,
        DeviceSkin.iphone3g, DeviceSkin.iphone4, DeviceSkin.iphone5, DeviceSkin.ipad)

    @Test fun theOriginalSkinKeepsTheButtonItWasDrawnWith() {
        val o = homeOrnament(CaseColour.ORIGINAL)
        assertEquals(Color(0xFF050506), o.well.last())
        assertEquals(Color(0xFF8E8E96), o.glyph)
    }

    @Test fun theWellTakesTheCaseColourInsteadOfBlack() {
        for (colour in cases) {
            val o = homeOrnament(colour)
            assertEquals("${colour.label}: the well is a gradient of two stops", 2, o.well.size)
            // Lit at the centre, deep at the edge: the dish reads whichever way the case is coloured.
            assertTrue("${colour.label}: the dish is not darker at its edge",
                lightness(o.well.last()) < lightness(o.well.first()))
            // The case's dominant channel stays the button's: a red phone gets a red button, not a grey one.
            val face = colour.face
            val well = o.well.first()
            val dominant = listOf(face.red, face.green, face.blue).withIndex().maxByOrNull { it.value }!!.index
            val channels = listOf(well.red, well.green, well.blue)
            assertEquals("${colour.label}: the button does not keep the case's hue", dominant,
                channels.withIndex().maxByOrNull { it.value }!!.index)
        }
    }

    @Test fun theButtonCanBePaintedApartFromTheCase() {
        // On a red case with a white button, the case must not be able to repaint the button: it is its own choice.
        val white = homeOrnament(HomeColour.WHITE, CaseColour.RED)
        val red = homeOrnament(HomeColour.RED, CaseColour.RED)
        assertTrue("a white button on a red phone came out red", white.well.first() != red.well.first())
        assertTrue("a white button did not come out pale", lightness(white.well.first()) > 0.8f)
        // What the hardware did is still the default: following the case is the case's own button, and following an
        // unrepainted device is the button the skins were drawn with.
        assertEquals(homeOrnament(CaseColour.RED), homeOrnament(HomeColour.FOLLOWS, CaseColour.RED))
        assertEquals(homeOrnament(CaseColour.ORIGINAL), homeOrnament(HomeColour.FOLLOWS, CaseColour.ORIGINAL))
    }

    @Test fun everyHomeChoicePaintsAButton() {
        for (home in HomeColour.entries) {
            val o = homeOrnament(home, CaseColour.RED)
            assertEquals("${home.label}: the button has no ring", 2, o.well.size)
            assertTrue("${home.label}: the ring has no metal", o.ring.size >= 5)
            assertEquals("${home.label}: the ring does not close", o.ring.first(), o.ring.last())
            assertTrue("${home.label}: the glyph disappears into the well",
                abs(lightness(o.glyph) - lightness(o.well.last())) > 0.15f)
        }
    }

    @Test fun theGlyphReadsAgainstTheWellItSitsIn() {
        for (colour in CaseColour.entries) {
            val o = homeOrnament(colour)
            assertTrue("${colour.label}: the glyph disappears into the well",
                abs(lightness(o.glyph) - lightness(o.well.last())) > 0.15f)
        }
    }

    @Test fun theMetalRingClosesWithoutASeam() {
        for (colour in CaseColour.entries) {
            val ring = homeOrnament(colour).ring
            assertTrue("${colour.label}: a sweep gradient needs two stops at least", ring.size >= 5)
            assertEquals("${colour.label}: the ring's sweep does not come back to where it started",
                ring.first(), ring.last())
        }
    }

    @Test fun aColouredCaseLeavesTheFrontGlassBlack() {
        // The 2G, 3G, 3GS, the iPads and the iPods were only ever sold with a black front: a red case belongs on the
        // band and the sides, not over the glass. Each skin keeps the front it was drawn with, which is black glass
        // but not always the same black.
        for (skin in skins.filter { !it.lightFront }) {
            val front = skin.withCase(CaseColour.RED).front
            assertEquals("a coloured case repainted a front glass", skin.front, front)
            assertTrue("a coloured case left the front glass light", lightness(front) < 0.2f)
        }
    }

    @Test fun theWhiteIphoneFiveTakesAPaleFrontAndTheDarkOneKeepsItsGlass() {
        assertEquals(CaseColour.WHITE.face, DeviceSkin.iphone5.withCase(CaseColour.WHITE).front)
        assertEquals(CaseColour.GOLD.face, DeviceSkin.iphone5.withCase(CaseColour.GOLD).front)
        // Its slate and black cases are the black-fronted 5, whatever the band is painted.
        assertEquals(Color(0xFF070708), DeviceSkin.iphone5.withCase(CaseColour.SILVER).front)
        assertEquals(Color(0xFF070708), DeviceSkin.iphone5.withCase(CaseColour.BLACK).front)
    }

    @Test fun everyPanelAndHomeButtonSitInsideTheFrontGlass() {
        for (skin in skins) {
            val left = skin.rimWidth + skin.bezel
            val top = skin.rimWidth + skin.bezel
            val right = skin.width - skin.rimWidth - skin.bezel
            val bottom = skin.height - skin.rimWidth - skin.bezel
            assertTrue("${skin.width}x${skin.height}: the bezel leaves no glass", right > left && bottom > top)
            assertTrue("${skin.width}x${skin.height}: the panel starts outside the glass", skin.screenLeft >= left)
            assertTrue("${skin.width}x${skin.height}: the panel runs out of the glass",
                skin.screenLeft + skin.screenWidth <= right)
            assertTrue("${skin.width}x${skin.height}: the panel starts above the glass", skin.screenTop >= top)
            assertTrue("${skin.width}x${skin.height}: the panel runs below the glass",
                skin.screenTop + skin.screenHeight <= bottom)
            assertTrue("${skin.width}x${skin.height}: the Home button runs out of the glass",
                skin.homeCenterY - skin.homeDiameter / 2 >= top && skin.homeCenterY + skin.homeDiameter / 2 <= bottom)
        }
    }

    @Test fun everyBoardIsDrawnAsTheDeviceItIs() {
        // One skin for "an iPhone" drew a 3G body around an iPhone 4's panel and a 2G's chrome band around both.
        assertEquals(DeviceSkin.iphone2g, DeviceSkin.forBoard("m68ap"))
        assertEquals(DeviceSkin.iphone2g, DeviceSkin.forBoard("n45ap"))
        assertEquals(DeviceSkin.iphone3g, DeviceSkin.forBoard("n82ap"))
        assertEquals(DeviceSkin.iphone3g, DeviceSkin.forBoard("n88ap"))
        assertEquals(DeviceSkin.iphone4, DeviceSkin.forBoard("n90ap"))
        assertEquals(DeviceSkin.iphone5, DeviceSkin.forBoard("n42ap"))
        assertEquals(DeviceSkin.ipad, DeviceSkin.forBoard("k48ap"))
        assertEquals(DeviceSkin.ipodTouch4, DeviceSkin.forBoard("n81ap"))
        assertEquals(DeviceSkin.ipodTouch2, DeviceSkin.forBoard("n72ap"))
        assertEquals(DeviceSkin.ipodTouch2, DeviceSkin.forBoard("n18ap"))
    }

    @Test fun aColourReachesTheSkinTheFrameDraws() {
        val drawn = DeviceSkin.iphone5.withCase(CaseColour.RED)
        assertEquals(CaseColour.RED, drawn.case)
        assertEquals(CaseColour.RED.face, drawn.face)
        // The phone's own measurements and its panel are not the case's to change.
        assertEquals(DeviceSkin.iphone5.width, drawn.width, 0f)
        assertEquals(DeviceSkin.iphone5.screenWidth, drawn.screenWidth, 0f)
        assertEquals(DeviceSkin.iphone5.bezel, drawn.bezel, 0f)
        assertEquals(CaseColour.ORIGINAL, DeviceSkin.iphone5.withCase(CaseColour.ORIGINAL).case)
    }
}
