package org.un1box.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/** Hardware button ids shared with the runtime (QEMU_IOS_BUTTON_*). */
internal object GuestButton { const val HOME = 0; const val POWER = 1; const val VOLUME_UP = 2; const val VOLUME_DOWN = 3 }

/**
 * Something seen in the black glass around the panel, in millimetres of the body: where its centre
 * is, and how big it is. A camera is a dot, so its width and height are the same.
 */
internal data class GlassDetail(val x: Float, val y: Float, val width: Float, val height: Float)

/**
 * Physical outline of the emulated device, in millimetres. The screen rectangle is placed so
 * the guest surface gets exactly the panel's aspect, so the presenter never letterboxes.
 */
internal data class DeviceSkin(
    val width: Float, val height: Float, val corner: Float,
    val screenLeft: Float, val screenTop: Float, val screenWidth: Float, val screenHeight: Float,
    val homeCenterY: Float, val homeDiameter: Float, val face: Color, val rim: List<Color>,
    /** The metal edge seen around the glass from the front. */
    val rimWidth: Float = 0.7f,
    /** Sleep/Wake on the top edge: its left end and length; null keeps the phones' proportions. */
    val power: Pair<Float, Float>? = null,
    /** Volume on the right edge (the iPad), and each button's top and length; null keeps the phones'. */
    val volumeRight: Boolean = false, val volumeUp: Pair<Float, Float>? = null, val volumeDown: Pair<Float, Float>? = null,
    /** The earpiece slot above the panel, and the front camera; null leaves the glass plain. */
    val earpiece: GlassDetail? = null, val frontCamera: GlassDetail? = null,
    /** The case [face] and [rim] were taken from, for the parts that follow it: the Home button's well and glyph. */
    val case: CaseColour = CaseColour.ORIGINAL,
    /** The band of [face] between the metal edge and the front glass, in millimetres, and the glass's own colour. */
    val bezel: Float = 2.4f, val front: Color = Color(0xFF070708),
    /** Devices sold with a white front (the iPhone 5): a pale case then takes the glass with it, as on the hardware. */
    val lightFront: Boolean = false,
    /** What the Home button is painted with: the case's own family, or a colour of its own. */
    val home: HomeColour = HomeColour.FOLLOWS,
    val tablet: Boolean = false,
) {
    /** Resize the material around the panel without changing the guest aspect or pixel grid. */
    fun withFrame(percent: Int): DeviceSkin {
        if (percent == 100) return this
        val f = percent / 100f
        val w = screenWidth + (width - screenWidth) * f
        val h = screenHeight + (height - screenHeight) * f
        val detailScale = minOf(f, 1f)
        val widthRatio = w / width
        fun GlassDetail.fit() = copy(x = x * widthRatio, y = y * f,
            width = this.width * detailScale, height = this.height * detailScale)
        return copy(width = w, height = h, corner = corner * detailScale,
            screenLeft = screenLeft * f, screenTop = screenTop * f,
            homeCenterY = h - (height - homeCenterY) * f,
            homeDiameter = minOf(homeDiameter, (height - screenTop - screenHeight) * f * .72f),
            bezel = bezel * detailScale, rimWidth = rimWidth * detailScale,
            earpiece = earpiece?.fit(), frontCamera = frontCamera?.fit(),
            power = power?.let { it.first * widthRatio to it.second })
    }

    companion object {
        /** Polished stainless: the iPhone 2G's bezel, the chrome rim of the iPods. */
        private val CHROME = listOf(Color(0xFFFBFBFD), Color(0xFF8E9098), Color(0xFF26262E))
        /** The iPhone 4's steel band: a flat satin line rather than the 2G's polished chrome. */
        private val STEEL = listOf(Color(0xFFEDEEF1), Color(0xFFA6A9B0), Color(0xFF43464C))
        /** Anodised slate, the iPhone 5 edge. */
        private val SLATE = listOf(Color(0xFFD8D9DF), Color(0xFF5C5E66), Color(0xFF1A1C22))
        /** Bead-blasted aluminium, the iPad's edge. */
        private val ALUMINIUM = listOf(Color(0xFFF7F8FA), Color(0xFFA2A4AB), Color(0xFF3E4046))
        /** The black glass a front is made of, for the faces that are glass to the edge (the 3G and 3GS). */
        private val GLASS = Color(0xFF0A0A0C)

        // The 2G (m68ap): 115 x 61 mm, 3.5" 320x480 panel, the widest polished chrome bezel of the phones here -- the
        // aluminium back wraps around the front and is what you see from this side. Home button 10.4 mm, sunk in the
        // glass well below the panel.
        val iphone2g = DeviceSkin(61f, 115f, 9.5f, 5.55f, 19.6f, 49.9f, 74.8f, 103.6f, 10.4f,
            Color(0xFF070708), CHROME, rimWidth = 0.9f, bezel = 2.5f,
            earpiece = GlassDetail(30.5f, 8.4f, 12.5f, 2.1f))
        // The 3G and 3GS (n82ap, n88ap): 115.5 x 62.1 mm, rounder than the 2G, and their front is black glass to the
        // edge -- the chrome only shows as the thin ring where the plastic back meets the glass.
        val iphone3g = DeviceSkin(62.1f, 115.5f, 11f, 6.1f, 20.3f, 49.9f, 74.8f, 105f, 10.5f,
            face = GLASS, rim = CHROME, rimWidth = 0.8f, bezel = 2.2f, front = GLASS,
            earpiece = GlassDetail(31.05f, 8.6f, 11.5f, 2f))
        // The iPhone 4 (n90ap): 115.2 x 58.6 mm, a flat steel band and two sheets of glass, sold black and white --
        // hence lightFront. Front camera left of the earpiece, as on the hardware.
        val iphone4 = DeviceSkin(58.6f, 115.2f, 9f, 4.35f, 20.2f, 49.9f, 74.8f, 104f, 10.4f,
            Color(0xFF070708), STEEL, rimWidth = 0.9f, bezel = 2.2f, lightFront = true,
            power = 34f to 10f, volumeUp = 21f to 7f, volumeDown = 30f to 7f,
            earpiece = GlassDetail(34.6f, 8.8f, 11f, 1.9f), frontCamera = GlassDetail(21.6f, 8.8f, 1.7f, 1.7f))
        // iPhone 5 (n42ap): 123.8 x 58.6 mm, a 4" 640x1136 panel at 326 ppi (49.9 x 88.5 mm), black glass, slate
        // band, the earpiece slot centred above the panel with the camera to its left.
        val iphone5 = DeviceSkin(58.6f, 123.8f, 8.5f, 4.35f, 17.65f, 49.9f, 88.5f, 115f, 10.9f,
            Color(0xFF070708), SLATE, rimWidth = 0.6f, bezel = 1.8f, lightFront = true,
            power = 38f to 11.5f, volumeUp = 22f to 7.5f, volumeDown = 32f to 7.5f,
            earpiece = GlassDetail(29.3f, 9.3f, 13f, 1.6f), frontCamera = GlassDetail(21.2f, 9.3f, 1.8f, 1.8f))
        // iPad (first generation): 242.8 x 189.7 mm, 9.7" 4:3 panel (197.1 x 147.8 mm) centred in the glass, a wide
        // aluminium rim, Sleep/Wake at the top right and the volume rocker on the right edge below the side switch.
        val ipad = DeviceSkin(189.7f, 242.8f, 13f, 20.95f, 22.85f, 147.8f, 197.1f, 231.4f, 11.5f,
            Color(0xFF070708), ALUMINIUM, tablet = true, rimWidth = 1f, bezel = 2.6f,
            power = 156f to 12f, volumeRight = true, volumeUp = 45f to 12f, volumeDown = 57.5f to 12f)
        // iPod touch 2nd generation and 3rd (n72ap, n18ap): 110 x 61.8 mm, 3.5" 320x480 panel, black glass, a thin
        // chrome rim -- the polished back seen edge-on.
        val ipodTouch2 = DeviceSkin(61.8f, 110f, 8.5f, 5.95f, 17.6f, 49.9f, 74.8f, 101.4f, 10.5f,
            Color(0xFF070708), CHROME, rimWidth = 0.7f, bezel = 1.8f)
        // iPod touch 4th generation (n81ap): 111 x 58.9 mm, 3.5" panel, flatter rim, sold black and white.
        // Its front camera sits centred over the panel, level with the top of the glass.
        val ipodTouch4 = DeviceSkin(58.9f, 111f, 7.5f, 4.5f, 18.1f, 49.9f, 74.8f, 102.3f, 9.6f,
            Color(0xFF070708), CHROME, rimWidth = 0.7f, bezel = 1.4f, lightFront = true,
            frontCamera = GlassDetail(29.45f, 9.4f, 1.8f, 1.8f))
        fun forBoard(board: String?): DeviceSkin = when {
            board == null -> ipodTouch2
            board.startsWith("n81") -> ipodTouch4
            board.startsWith("n42") -> iphone5
            board.startsWith("k48") -> ipad
            board.startsWith("n90") -> iphone4
            board.startsWith("n82") || board.startsWith("n88") -> iphone3g
            board.startsWith("m68") || board.startsWith("n45") -> iphone2g
            else -> ipodTouch2
        }
    }
}

/**
 * The guest screen inside a drawn device, scaled to the largest size that fits, with its
 * Home, Sleep/Wake and volume buttons as real controls (press and hold is forwarded as
 * held, so the power-off slider and screenshots work as on hardware).
 */
@Composable
internal fun DeviceFrame(skin: DeviceSkin, enabled: Boolean, button: (Int, Boolean) -> Unit, screen: @Composable (Modifier) -> Unit,
                         modifier: Modifier = Modifier, haptics: Boolean = true, pixels: IntSize? = null, multiple: Int = 0,
                         realPxPerMm: Float? = null, hardware: DeviceHardware? = null) {
    // Not clipped: the device page lets the drawn device run under its dock and off the screen's edges.
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val density = LocalDensity.current.density
        // The room, for the Screen scaling preview's prediction of this view.
        val room = IntSize((maxWidth.value * density).toInt(), (maxHeight.value * density).toInt())
        SideEffect { DeviceViewRoom.size = room }
        // Pixel perfect (pixels given): a whole multiple of the screen's pixels, the screen exactly that many physical
        // pixels (the drawn millimetres are a hair off the panel's aspect). Real size: the phone's measured density.
        val fit = deviceViewFit(skin, pixels ?: IntSize(320, 480), maxWidth.value, maxHeight.value, density,
            if (pixels != null) ScreenScaling.PIXEL_PERFECT else ScreenScaling.SMOOTH, multiple, realPxPerMm)
        val whole = fit.whole
        val scale = fit.scale
        val screenSize = if (whole > 0) with(LocalDensity.current) { (whole * pixels!!.width).toDp() to (whole * pixels.height).toDp() } else null
        val feedback = LocalHapticFeedback.current
        val haptic = { if (haptics) feedback.performHapticFeedback(HapticFeedbackType.LongPress) }
        // When only the screen fits, the device is drawn around it centred on the screen and cut off at the edges.
        val crop = if (fit.cropped) Modifier.wrapContentSize(unbounded = true).then(centredOnScreen(skin, scale)) else Modifier
        if (hardware != null) DeviceModel(hardware, skin, scale, screenSize, if (fit.cropped) centredOnScreen(skin, scale) else Modifier, enabled = enabled, button = button, haptic = haptic, screen = screen)
        else DeviceBody(skin, scale, screenSize, crop, controls = true, enabled = enabled, button = button, haptic = haptic, screen = screen)
    }
}

/** The offset that puts the drawn device's screen, rather than its body, in the middle of its room. */
internal fun centredOnScreen(skin: DeviceSkin, scale: Float): Modifier {
    val m = DEVICE_MARGIN
    return Modifier.offset(((skin.width + 2 * m) / 2 - (m + skin.screenLeft + skin.screenWidth / 2)).times(scale).dp,
        ((skin.height + 2 * m) / 2 - (m + skin.screenTop + skin.screenHeight / 2)).times(scale).dp)
}

/**
 * The drawn device at [scale] dp per millimetre, its side buttons in the margin around it, [screen] in its glass
 * ([screenSize] when the screen must be an exact size, else the panel's millimetres). With [controls] the buttons are
 * real (DeviceFrame); without, it's only a picture (the Screen scaling preview).
 */
@Composable
internal fun DeviceBody(skin: DeviceSkin, scale: Float, screenSize: Pair<Dp, Dp>?, modifier: Modifier, controls: Boolean,
                        enabled: Boolean = false, button: (Int, Boolean) -> Unit = { _, _ -> }, haptic: () -> Unit = {},
                        screen: @Composable (Modifier) -> Unit) {
    val margin = DEVICE_MARGIN
    fun mm(value: Float): Dp = (value * scale).dp
    // Sleep/Wake on the top edge, right of centre; volume on the upper left side. The list is built
    // once per skin, not per composition: a device page recomposes on every status change, and the
    // labels' test tags used to be a regex and two string copies per button each time.
    val buttons = remember(skin) { sideButtons(skin, margin) }
    // Brushes and strokes that do not depend on the drawn size (colour lists, fractional stops, or
    // Offset.Infinite) are built once too, so a redraw only issues the draw commands.
    val sideBrush = remember(skin) { Brush.linearGradient(listOf(skin.rim.first(), skin.rim.last())) }
    val metal = remember(skin) { Brush.linearGradient(skin.rim) }
    val chamfer = remember { Brush.linearGradient(listOf(Color.White.copy(alpha = 0.55f), Color.Transparent, Color.Black.copy(alpha = 0.45f))) }
    val studioLight = remember {
        Brush.linearGradient(
            0.16f to Color.Transparent,
            0.29f to Color.White.copy(alpha = 0.040f),
            0.38f to Color.White.copy(alpha = 0.075f),
            0.47f to Color.White.copy(alpha = 0.030f),
            0.62f to Color.Transparent,
            1f to Color.Black.copy(alpha = 0.20f),
            start = Offset.Zero, end = Offset.Infinite)
    }
    // The metal turns away from the studio light on the right and catches it on the left. Without this the band
    // is one flat colour on all four sides, which is what made the drawn device read as a printed rectangle.
    val rimSheen = remember {
        Brush.horizontalGradient(0f to Color.White.copy(alpha = 0.26f), 0.16f to Color.White.copy(alpha = 0.07f),
            0.5f to Color.Transparent, 0.84f to Color.Black.copy(alpha = 0.06f), 1f to Color.Black.copy(alpha = 0.18f))
    }
    val frontShade = remember {
        Brush.verticalGradient(0f to Color.White.copy(alpha = 0.10f), 0.03f to Color.Transparent,
            0.95f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.18f))
    }
    Box(modifier.requiredSize(mm(skin.width + 2 * margin), mm(skin.height + 2 * margin))) {
        // The side buttons go down first: the body's edge then covers the ends that disappear into it,
        // and each one carries a line of light along its top so it reads as metal and not a stripe.
        val sideShape = RoundedCornerShape(mm(0.55f))
        val sideLight = remember(scale) { BorderStroke(mm(0.12f), Color.White.copy(alpha = 0.18f)) }
        for (b in buttons)
            Box(Modifier.offset(mm(b.left), mm(b.top)).size(mm(b.width), mm(b.height))
                .background(sideBrush, sideShape)
                .border(sideLight, sideShape))
        val body = RoundedCornerShape(mm(skin.corner))
        val glass = RoundedCornerShape(mm(skin.corner - skin.rimWidth))
        Box(Modifier.offset(mm(margin), mm(margin)).size(mm(skin.width), mm(skin.height))
            .shadow(mm(6f), body, ambientColor = Color.Black, spotColor = Color.Black)
            // One light for the whole body: the metal is bright where it faces the top left and dark
            // where it turns away, and its outermost pixel is an occlusion line against the page.
            .background(metal, body)
            .background(rimSheen, body)
            .border(BorderStroke(mm(0.14f), Color.Black.copy(alpha = 0.5f)), body)
            .padding(mm(skin.rimWidth))
            .background(skin.face, glass)
            // The polished chamfer where the metal turns into the glass: lit on the same side as the
            // metal, a dark line on the other.
            .border(BorderStroke(mm(0.16f), chamfer), glass)) {
            // The front glass the panel sits in, inset from the case by the bezel: black on the classic devices
            // whichever colour the case is, so the case shows in the band around it and on the sides, as on the
            // hardware -- a 2G's front was black whatever its back was. The devices sold with a white front take the
            // case's colour here instead (skin.front, set by withCase).
            val glassShape = RoundedCornerShape(mm(maxOf(skin.corner - skin.rimWidth - skin.bezel, 0.5f)))
            Box(Modifier.offset(mm(skin.bezel), mm(skin.bezel))
                .size(mm(skin.width - 2 * skin.rimWidth - 2 * skin.bezel), mm(skin.height - 2 * skin.rimWidth - 2 * skin.bezel))
                .background(skin.front, glassShape)) {
                // The studio light on the glass: one soft band across the diagonal, and the light falling away at
                // the top and the bottom of the dished front. This is what reads as glass; a flat black rectangle
                // is what made every device here look like one another.
                Box(Modifier.matchParentSize().background(studioLight, glassShape))
                Box(Modifier.matchParentSize().background(frontShade, glassShape))
            }
            skin.earpiece?.let { Earpiece(it, skin.rimWidth, scale) }
            skin.frontCamera?.let { FrontCamera(it, skin.rimWidth, scale) }
            // The panel sits in a hairline of its own shadow, so it reads as sunk into the glass.
            val screenW = screenSize?.first ?: mm(skin.screenWidth)
            val screenH = screenSize?.second ?: mm(skin.screenHeight)
            Box(Modifier.offset(mm(skin.screenLeft - skin.rimWidth - 0.3f), mm(skin.screenTop - skin.rimWidth - 0.3f))
                .size(screenW + mm(0.6f), screenH + mm(0.6f))
                .background(Color.Black, RoundedCornerShape(mm(0.4f))))
            screen(Modifier.offset(mm(skin.screenLeft - skin.rimWidth), mm(skin.screenTop - skin.rimWidth))
                .size(screenW, screenH))
            HomeButton(Modifier.offset(mm(skin.width / 2 - skin.homeDiameter / 2 - skin.rimWidth), mm(skin.homeCenterY - skin.homeDiameter / 2 - skin.rimWidth))
                .size(mm(skin.homeDiameter)), skin.case, skin.home, controls, enabled, button, haptic)
        }
        // Centre each hit area on the physical key and keep it outside the panel.
        if (controls) for (b in buttons) {
            val top = b.id == GuestButton.POWER
            // A slim frame must not put an invisible volume key over the screen.
            val w = if (top) 48.dp else minOf(48.dp, mm(2 * skin.screenLeft))
            val h = if (top) minOf(48.dp, mm(2 * skin.screenTop)) else 48.dp
            Box(Modifier.offset(mm(b.left + b.width / 2) - w / 2, mm(b.top + b.height / 2) - h / 2).size(w, h)
                .semantics { contentDescription = b.label; role = Role.Button }
                .testTag(b.tag)
                .held(enabled, b.id, button, haptic))
        }
    }
}

/** A side button on the drawn body: its id, the label its touch target carries, its test tag, and
 * its rectangle (left, top, width, height) in millimetres of the body's outer box. */
internal class SideButton(val id: Int, val label: String, val tag: String,
                          val left: Float, val top: Float, val width: Float, val height: Float)

/**
 * Sleep/Wake on the top edge, right of centre; volume on the upper left side (the right edge on the
 * iPad). Fixed per skin, so the list is remembered instead of rebuilt on every composition.
 */
internal fun sideButtons(skin: DeviceSkin, margin: Float): List<SideButton> {
    val side = skin.height * 0.065f
    val power = skin.power ?: (skin.width * 0.62f to skin.width * 0.2f)
    val up = skin.volumeUp ?: (skin.height * 0.13f to side)
    val down = skin.volumeDown ?: (skin.height * 0.21f to side)
    val volumeX = if (skin.volumeRight) margin + skin.width - 0.7f else margin - 1.3f
    return listOf(
        SideButton(GuestButton.POWER, "Sleep/Wake", "device_sleep_wake",
            margin + power.first, margin - 1.4f, power.second, 2f),
        SideButton(GuestButton.VOLUME_UP, "Volume up", "device_volume_up",
            volumeX, margin + up.first, 2f, up.second),
        SideButton(GuestButton.VOLUME_DOWN, "Volume down", "device_volume_down",
            volumeX, margin + down.first, 2f, down.second))
}

internal fun Modifier.held(enabled: Boolean, id: Int, button: (Int, Boolean) -> Unit, haptic: () -> Unit) =
    pointerInput(enabled, id) {
        if (!enabled) return@pointerInput
        detectTapGestures(onPress = {
            haptic(); button(id, true)
            try { tryAwaitRelease() } finally { button(id, false) }
        })
    }

/** The earpiece slot: a pill cut into the glass, with the slits of its grille inside it. */
@Composable
internal fun Earpiece(detail: GlassDetail, rimWidth: Float, scale: Float) {
    fun mm(value: Float): Dp = (value * scale).dp
    val shape = RoundedCornerShape(mm(detail.height / 2))
    // The cut's own shadow along its top, the mesh at the bottom: this is what makes the slot read as a hole
    // rather than a stripe painted on the glass.
    val slot = remember { Brush.verticalGradient(listOf(Color(0xFF15151A), Color(0xFF030304), Color(0xFF0E0E12))) }
    val lip = remember { Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent)) }
    Box(Modifier.offset(mm(detail.x - detail.width / 2 - rimWidth), mm(detail.y - detail.height / 2 - rimWidth))
        .size(mm(detail.width), mm(detail.height))
        .background(slot, shape)
        .border(BorderStroke(mm(0.1f), Color.Black.copy(alpha = 0.85f)), shape)
        .padding(mm(0.28f))
        .background(Color(0xFF040405), shape),
        contentAlignment = Alignment.Center) {
        Box(Modifier.matchParentSize().background(lip, shape))
        Column(verticalArrangement = Arrangement.spacedBy(mm(0.2f))) {
            repeat(3) { Box(Modifier.size(mm(detail.width * 0.82f), mm(0.13f)).background(Color(0xFF101014))) }
        }
    }
}

/** The front camera: a lens set into the glass, with the one catch of light a lens shows from straight on. */
@Composable
internal fun FrontCamera(detail: GlassDetail, rimWidth: Float, scale: Float) {
    fun mm(value: Float): Dp = (value * scale).dp
    val lens = remember { Brush.radialGradient(listOf(Color(0xFF35485E), Color(0xFF080A10))) }
    Box(Modifier.offset(mm(detail.x - detail.width / 2 - rimWidth), mm(detail.y - detail.height / 2 - rimWidth))
        .size(mm(detail.width), mm(detail.height))
        .background(lens, CircleShape)
        .border(BorderStroke(mm(0.1f), Color(0xFF0C0C10)), CircleShape)
        .padding(mm(0.22f))
        .background(Color(0xFF06070A), CircleShape),
        contentAlignment = Alignment.TopStart) {
        Box(Modifier.offset(mm(detail.width * 0.22f), mm(detail.height * 0.22f))
            .size(mm(detail.width * 0.26f))
            .background(Color.White.copy(alpha = 0.55f), CircleShape))
    }
}

@Composable
internal fun HomeButton(modifier: Modifier, case: CaseColour, home: HomeColour, controls: Boolean, enabled: Boolean,
                       button: (Int, Boolean) -> Unit, haptic: () -> Unit) {
    val ring = with(LocalDensity.current) { 1.dp }
    // The dished well in the chosen colour (the case's, unless the button was painted on its own), the polished ring
    // around it, and the glyph's outline: one ornament per choice, built once.
    val ornament = remember(case, home) { homeOrnament(home, case) }
    val well = remember(ornament) { Brush.radialGradient(ornament.well) }
    val polish = remember(ornament) { Brush.sweepGradient(ornament.ring) }
    val control = if (controls) Modifier.semantics { contentDescription = "Home"; role = Role.Button }.testTag("device_home")
        .held(enabled, GuestButton.HOME, button, haptic) else Modifier
    Box(modifier.then(control)
        // The polished ring the button is set into -- a sweep gradient, so the metal turns bright at
        // one side of the circle and dark at the other, as a ring does -- then the dished glass.
        .background(well, CircleShape)
        .border(BorderStroke(ring, polish), CircleShape),
        contentAlignment = Alignment.Center) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(Modifier.size(maxWidth * 0.37f)
                .border(BorderStroke(maxWidth * 0.012f, ornament.glyph), RoundedCornerShape(maxWidth * 0.10f)))
        }
    }
}
