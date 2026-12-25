package org.un1box.android

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * The case the app draws the device in.
 *
 * Only the drawing changes: the guest is the same firmware either way, and nothing about this
 * reaches it. [face] is the front of the body -- the glass the panel sits in, which is what a
 * black iPad turns red in -- and [rim] is the metal edge seen around it, drawn light to dark the
 * way the polished chamfer is.
 */
enum class CaseColour(val label: String, val face: Color, val rim: List<Color>) {
    /** The skin's own colours, as the device was sold. */
    ORIGINAL("Original", Color.Unspecified, emptyList()),
    BLACK("Black", Color(0xFF070708), listOf(Color(0xFF6E7076), Color(0xFF2E3036), Color(0xFF0E0F12))),
    WHITE("White", Color(0xFFF3F3F5), listOf(Color(0xFFFFFFFF), Color(0xFFC9CBD1), Color(0xFF8A8C93))),
    SILVER("Silver", Color(0xFF14161A), listOf(Color(0xFFF7F8FA), Color(0xFFA2A4AB), Color(0xFF3E4046))),
    RED("Red", Color(0xFFC8102E), listOf(Color(0xFFFF7A70), Color(0xFFC8102E), Color(0xFF6B0A18))),
    BLUE("Blue", Color(0xFF1B4F9C), listOf(Color(0xFF7FA8E8), Color(0xFF1B4F9C), Color(0xFF0B2350))),
    GREEN("Green", Color(0xFF2E6B3F), listOf(Color(0xFF7FC79A), Color(0xFF2E6B3F), Color(0xFF12331E))),
    PINK("Pink", Color(0xFFC75B7A), listOf(Color(0xFFFFB3C4), Color(0xFFC75B7A), Color(0xFF6E2740))),
    GOLD("Gold", Color(0xFFE9DBB5), listOf(Color(0xFFFFF3CE), Color(0xFFD9C08A), Color(0xFF8A6F35))),
}

/**
 * The Home button a case draws: [well] is the dished glass inside the metal ring (centre first), [ring] the polished
 * metal the button is set into, and [glyph] the rounded square cut into the glass. The ring stays metal on every case
 * -- it is metal on the hardware -- but the well comes from the case's own front, so the button is no longer black on a
 * white phone or a red one.
 */
internal data class HomeOrnament(val well: List<Color>, val ring: List<Color>, val glyph: Color)

/** How light a colour is, 0 (black) to 1 (white): decides the glyph, which has to read against the well. */
internal fun lightness(colour: Color): Float = 0.2126f * colour.red + 0.7152f * colour.green + 0.0722f * colour.blue

/** The well and the glyph of each case. [CaseColour.ORIGINAL] keeps the button the skins were drawn with. */
internal fun homeOrnament(colour: CaseColour): HomeOrnament {
    if (colour == CaseColour.ORIGINAL) return HomeOrnament(
        well = listOf(Color(0xFF1B1B1F), Color(0xFF050506)),
        ring = listOf(Color(0xFFF4F4F8), Color(0xFF9A9AA2), Color(0xFF3E3E46), Color(0xFF8A8A92), Color(0xFFF4F4F8)),
        glyph = Color(0xFF8E8E96))
    val face = colour.face
    // A white or gold front keeps the pale dish and the grey square a white iPhone has; anything darker takes the
    // case's own hue, lit where the light falls and deep at the edge of the dish.
    val pale = lightness(face) > 0.6f
    val well = if (pale) listOf(lerp(face, Color.White, 0.45f), lerp(face, Color.Black, 0.18f))
               else listOf(lerp(face, Color.White, 0.20f), lerp(face, Color.Black, 0.62f))
    val glyph = if (pale) Color(0xFF7E8087) else Color(0xFFC9CBD1)
    // A sweep gradient has to come back where it started, or the ring shows a seam where it closes -- and with three
    // stops a polished chamfer reads as a flat band, so the case's metal is drawn out to five, as the skins' own ring is.
    val metal = colour.rim.ifEmpty { listOf(lerp(face, Color.White, 0.5f), face, lerp(face, Color.Black, 0.5f)) }
    val ring = listOf(metal[0], lerp(metal[0], metal[1], 0.5f), metal[1], lerp(metal[1], metal[2], 0.5f), metal[2])
    return HomeOrnament(well, ring + ring.first(), glyph)
}

/**
 * What the Home button is made of, chosen apart from the case. [FOLLOWS] is what the hardware did -- a button in the
 * same family as the front, black on a black phone and pale on a white one -- and the rest paint the button on their
 * own, which no iPhone ever shipped, but a drawn one can.
 */
enum class HomeColour(val label: String) {
    FOLLOWS("Like the case"),
    BLACK("Black"),
    WHITE("White"),
    SILVER("Silver"),
    RED("Red"),
    BLUE("Blue"),
    GREEN("Green"),
    PINK("Pink"),
    GOLD("Gold"),
}

/** The button for a case and a choice of its own: [HomeColour.FOLLOWS] takes the case, anything else paints itself. */
internal fun homeOrnament(home: HomeColour, case: CaseColour): HomeOrnament =
    if (home == HomeColour.FOLLOWS) homeOrnament(case) else homeOrnament(CaseColour.valueOf(home.name))

/** The device with the Home button painted on its own, apart from the case. */
internal fun DeviceSkin.withHome(home: HomeColour): DeviceSkin = copy(home = home)

/**
 * The device in a chosen case: the front, the metal edge and the Home button follow the colour, the measurements,
 * the panel and the side buttons stay the skin's own. [CaseColour.ORIGINAL] keeps the skin untouched.
 */
internal fun DeviceSkin.withCase(colour: CaseColour): DeviceSkin = when (colour) {
    CaseColour.ORIGINAL -> this
    // The band and the metal edge take the colour; the front glass does too only on a device sold with a white
    // front, because a red back never made a black-fronted phone into a red one.
    else -> copy(face = colour.face, rim = colour.rim, case = colour,
        front = if (lightFront && lightness(colour.face) > 0.6f) colour.face else this.front)
}
