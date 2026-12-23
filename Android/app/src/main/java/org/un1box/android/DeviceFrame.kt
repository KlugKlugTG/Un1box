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
) {
    companion object {
        // iPod touch 2nd generation: 110 x 61.8 mm, 3.5" 320x480 panel, black glass, chrome back.
        val ipodTouch2 = DeviceSkin(61.8f, 110f, 8.5f, 5.95f, 17.6f, 49.9f, 74.8f, 101.4f, 10.5f,
            Color(0xFF0B0B0C), listOf(Color(0xFFE8E8EA), Color(0xFF8E8E93), Color(0xFFD1D1D6)))
        // iPod touch 4th generation: 111 x 58.9 mm, 3.5" panel, flatter rim.
        // Its front camera sits centred over the panel, level with the top of the glass.
        val ipodTouch4 = DeviceSkin(58.9f, 111f, 7.5f, 4.5f, 18.1f, 49.9f, 74.8f, 102.3f, 9.6f,
            Color(0xFF0B0B0C), listOf(Color(0xFFD9D9DC), Color(0xFF9A9AA0), Color(0xFFC7C7CC)),
            frontCamera = GlassDetail(29.45f, 9.4f, 1.8f, 1.8f))
        // The 3G and 3GS have no front camera: the glass carries the earpiece slot and nothing else.
        val iphone = DeviceSkin(62.1f, 115.5f, 9f, 6.1f, 20.3f, 49.9f, 74.8f, 105.6f, 10.5f,
            Color(0xFF0B0B0C), listOf(Color(0xFFC7C7CC), Color(0xFF6E6E73), Color(0xFFAEAEB2)),
            earpiece = GlassDetail(31.05f, 8.6f, 16f, 1.6f))
        // iPhone 5: 123.8 x 58.6 mm, a 4" 640x1136 panel at 326 ppi (49.9 x 88.5 mm), black glass, slate rim.
        val iphone5 = DeviceSkin(58.6f, 123.8f, 8.5f, 4.35f, 17.65f, 49.9f, 88.5f, 115f, 10.9f,
            Color(0xFF0B0B0C), listOf(Color(0xFF5A5A5E), Color(0xFF2C2C2E), Color(0xFF48484A)),
            power = 38f to 11.5f, volumeUp = 22f to 7.5f, volumeDown = 32f to 7.5f,
            earpiece = GlassDetail(29.3f, 9.3f, 15f, 1.5f), frontCamera = GlassDetail(21.2f, 9.3f, 1.8f, 1.8f))
        // iPad (first generation): 242.8 x 189.7 mm, 9.7" 4:3 panel (197.1 x 147.8 mm) centred in the glass, a wide
        // aluminium rim, Sleep/Wake at the top right and the volume rocker on the right edge below the side switch.
        val ipad = DeviceSkin(189.7f, 242.8f, 13f, 20.95f, 22.85f, 147.8f, 197.1f, 231.4f, 11.5f,
            Color(0xFF0B0B0C), listOf(Color(0xFFD1D1D6), Color(0xFF8E8E93), Color(0xFFC7C7CC)),
            rimWidth = 2.4f, power = 156f to 12f, volumeRight = true, volumeUp = 45f to 12f, volumeDown = 57.5f to 12f)
        fun forBoard(board: String?): DeviceSkin = when {
            board == null -> ipodTouch2
            board.startsWith("n81") -> ipodTouch4
            board.startsWith("n42") -> iphone5
            board.startsWith("k48") -> ipad
            board.startsWith("m68") || board.startsWith("n82") || board.startsWith("n88") || board.startsWith("n90") -> iphone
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
                         realPxPerMm: Float? = null) {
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
        DeviceBody(skin, scale, screenSize, crop, controls = true, enabled = enabled, button = button, haptic = haptic, screen = screen)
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
    // Sleep/Wake on the top edge, right of centre; volume on the upper left side. Each is
    // (left, top, width, height) in mm of the outer box, drawn under the body's edge.
    val side = skin.height * 0.065f
    val power = skin.power ?: (skin.width * 0.62f to skin.width * 0.2f)
    val up = skin.volumeUp ?: (skin.height * 0.13f to side)
    val down = skin.volumeDown ?: (skin.height * 0.21f to side)
    val volumeX = if (skin.volumeRight) margin + skin.width - 0.7f else margin - 1.3f
    val buttons = listOf(
        Triple(GuestButton.POWER, "Sleep/Wake", floatArrayOf(margin + power.first, margin - 1.4f, power.second, 2f)),
        Triple(GuestButton.VOLUME_UP, "Volume up", floatArrayOf(volumeX, margin + up.first, 2f, up.second)),
        Triple(GuestButton.VOLUME_DOWN, "Volume down", floatArrayOf(volumeX, margin + down.first, 2f, down.second)))
    Box(modifier.requiredSize(mm(skin.width + 2 * margin), mm(skin.height + 2 * margin))) {
        // The side buttons go down first: the body's edge then covers the ends that disappear into it,
        // and each one carries a line of light along its top so it reads as metal and not a stripe.
        val sideShape = RoundedCornerShape(mm(0.55f))
        for ((_, _, r) in buttons)
            Box(Modifier.offset(mm(r[0]), mm(r[1])).size(mm(r[2]), mm(r[3]))
                .background(Brush.linearGradient(listOf(skin.rim.first(), skin.rim.last())), sideShape)
                .border(BorderStroke(mm(0.12f), Color.White.copy(alpha = 0.18f)), sideShape))
        val body = RoundedCornerShape(mm(skin.corner))
        val glass = RoundedCornerShape(mm(skin.corner - skin.rimWidth))
        Box(Modifier.offset(mm(margin), mm(margin)).size(mm(skin.width), mm(skin.height))
            .shadow(mm(6f), body, ambientColor = Color.Black, spotColor = Color.Black)
            // The metal edge lit from the top left: the chrome itself is the skin's gradient, and a
            // hairline over it is the chamfer turning over into the glass -- bright on the side that
            // catches the light, dark on the other.
            .background(Brush.linearGradient(skin.rim), body)
            .border(BorderStroke(mm(0.18f), Brush.linearGradient(listOf(Color.White.copy(alpha = 0.62f), Color.Transparent, Color.Black.copy(alpha = 0.5f)))), body)
            .padding(mm(skin.rimWidth))
            .background(skin.face, glass)
            .border(BorderStroke(mm(0.12f), Color.Black.copy(alpha = 0.9f)), glass)) {
            // The glass catches the light along one diagonal and falls away at the top and the bottom,
            // the way a dished front does. Without these a black face is one flat rectangle, which is
            // what made every device here look like every other one.
            Box(Modifier.matchParentSize().background(
                Brush.linearGradient(listOf(Color.White.copy(alpha = 0.035f), Color.Transparent, Color.Black.copy(alpha = 0.12f))), glass))
            Box(Modifier.matchParentSize().background(
                Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.26f), 0.04f to Color.Transparent,
                    0.96f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.22f)), glass))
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
                .size(mm(skin.homeDiameter)), controls, enabled, button, haptic)
        }
        // A drawn side button is a few millimetres; its touch target is at least 48dp, centred on it.
        if (controls) for ((id, label, r) in buttons) {
            val w = maxOf(mm(r[2]), 48.dp); val h = maxOf(mm(r[3]), 48.dp)
            Box(Modifier.offset(mm(r[0] + r[2] / 2) - w / 2, mm(r[1] + r[3] / 2) - h / 2).size(w, h)
                .semantics { contentDescription = label; role = Role.Button }
                .testTag("device_" + label.lowercase().replace(Regex("[^a-z]+"), "_"))
                .held(enabled, id, button, haptic))
        }
    }
}

internal fun Modifier.held(enabled: Boolean, id: Int, button: (Int, Boolean) -> Unit, haptic: () -> Unit) =
    pointerInput(enabled, id) {
        if (!enabled) return@pointerInput
        detectTapGestures(onPress = {
            haptic(); button(id, true)
            try { tryAwaitRelease() } finally { button(id, false) }
        })
    }

/** The earpiece slot: a dark pill cut into the glass, with the metal of its grille catching the light. */
@Composable
private fun Earpiece(detail: GlassDetail, rimWidth: Float, scale: Float) {
    fun mm(value: Float): Dp = (value * scale).dp
    val shape = RoundedCornerShape(mm(detail.height / 2))
    Box(Modifier.offset(mm(detail.x - detail.width / 2 - rimWidth), mm(detail.y - detail.height / 2 - rimWidth))
        .size(mm(detail.width), mm(detail.height))
        .background(Color(0xFF070708), shape)
        .border(BorderStroke(mm(0.1f), Color.White.copy(alpha = 0.14f)), shape))
}

/** The front camera: a lens in the glass, with the one catch of light a lens shows from straight on. */
@Composable
private fun FrontCamera(detail: GlassDetail, rimWidth: Float, scale: Float) {
    fun mm(value: Float): Dp = (value * scale).dp
    Box(Modifier.offset(mm(detail.x - detail.width / 2 - rimWidth), mm(detail.y - detail.height / 2 - rimWidth))
        .size(mm(detail.width), mm(detail.height))
        .background(Brush.radialGradient(listOf(Color(0xFF3E5064), Color(0xFF07080C))), CircleShape)
        .border(BorderStroke(mm(0.08f), Color(0xFF101014)), CircleShape),
        contentAlignment = Alignment.TopStart) {
        Box(Modifier.offset(mm(detail.width * 0.18f), mm(detail.height * 0.18f))
            .size(mm(detail.width * 0.28f))
            .background(Color.White.copy(alpha = 0.5f), CircleShape))
    }
}

@Composable
private fun HomeButton(modifier: Modifier, controls: Boolean, enabled: Boolean, button: (Int, Boolean) -> Unit, haptic: () -> Unit) {
    val ring = with(LocalDensity.current) { 1.dp }
    val control = if (controls) Modifier.semantics { contentDescription = "Home"; role = Role.Button }.testTag("device_home")
        .held(enabled, GuestButton.HOME, button, haptic) else Modifier
    Box(modifier.then(control)
        // The polished ring the button is set into, then the dished glass inside it.
        .background(Brush.linearGradient(listOf(Color(0xFFF2F2F4), Color(0xFFA2A2A8), Color(0xFFDEDEE2), Color(0xFF8C8C92))), CircleShape)
        .padding(ring)
        .background(Brush.radialGradient(listOf(Color(0xFF232327), Color(0xFF08080A))), CircleShape)
        .border(ring, Color(0xFF3C3C40), CircleShape),
        contentAlignment = Alignment.Center) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(Modifier.size(maxWidth * 0.38f).border(ring, Color(0xFF9A9AA0), RoundedCornerShape(maxWidth * 0.11f)))
        }
    }
}
