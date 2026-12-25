package org.un1box.android

import androidx.compose.ui.graphics.Color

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
 * The device in a chosen case: the front and the metal edge follow the colour, the measurements,
 * the panel and the buttons stay the skin's own. [CaseColour.ORIGINAL] keeps the skin untouched.
 */
internal fun DeviceSkin.withCase(colour: CaseColour): DeviceSkin = when (colour) {
    CaseColour.ORIGINAL -> this
    else -> copy(face = colour.face, rim = colour.rim)
}
