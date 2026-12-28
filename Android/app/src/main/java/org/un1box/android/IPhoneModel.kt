package org.un1box.android

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.*

/** Orthographic projection of Rx(pitch) Ry(yaw), millimetres, +Z towards the viewer. */
internal class PhonePose(yaw: Float, pitch: Float) {
    val cy = cos(yaw)
    val sy = sin(yaw)
    val cp = cos(pitch)
    val sp = sin(pitch)
    val facing = cy * cp
    fun project(x: Float, y: Float, z: Float) =
        Offset(cy * x + sy * z, cp * y + sp * (sy * x - cy * z))

    // Factor the projected XY basis into two rotations and a foreshortening.
    // Compose can then hit-test the exact same plane as the shell renderer.
    val outer = atan2(-sp * cy, sy) * (180f / PI.toFloat())
    val inner = atan2(sp, cp * sy) * (180f / PI.toFloat())
}

@Composable
internal fun DeviceModel(
    skin: DeviceSkin, scale: Float, screenSize: Pair<Dp, Dp>?, modifier: Modifier,
    preview: Boolean = false, enabled: Boolean = false,
    button: (Int, Boolean) -> Unit = { _, _ -> }, haptic: () -> Unit = {},
    screen: @Composable (Modifier) -> Unit
) {
    var angles by remember(skin.tablet) { mutableStateOf(if (preview) Offset(.49f, -.19f) else Offset.Zero) }
    val pose = remember(angles) { PhonePose(angles.x, angles.y) }
    val shell = remember(skin) { DeviceShell(skin) }
    fun mm(n: Float) = (n * scale).dp
    val front = pose.facing > .006f
    Box(modifier.fillMaxSize().testTag(if (skin.tablet) "ipad_model" else "iphone_2g_model"), contentAlignment = Alignment.Center) {
        // A sibling behind the screen never takes a drag that began in iOS.
        Box(Modifier.matchParentSize().pointerInput(Unit) {
            detectTapGestures(onDoubleTap = { angles = Offset.Zero })
        }.pointerInput(scale, skin.width) {
            val speed = PI.toFloat() / mm(skin.width).toPx()
            detectDragGestures { change, delta ->
                change.consume()
                angles = Offset((angles.x + delta.x * speed) % (2f * PI.toFloat()),
                    (angles.y - delta.y * speed).coerceIn(-1.36f, 1.36f))
            }
        }.drawBehind {
            shell.draw(drawContext.canvas.nativeCanvas, center, mm(1f).toPx(), pose)
        })
        // Keep the worker surface alive while the rear is visible. Move it
        // outside hit testing as well as hiding the glass at grazing angles.
        Box(Modifier.requiredSize(mm(skin.width), mm(skin.height)).graphicsLayer {
            val shift = pose.project(0f, 0f, shell.frontDepth) * mm(1f).toPx()
            translationX = if (front) shift.x else -100000f
            translationY = shift.y
            rotationZ = pose.outer
            scaleX = if (front) pose.facing else 1f
            alpha = if (front) 1f else 0f
        }.graphicsLayer { rotationZ = pose.inner }) {
            val shape = RoundedCornerShape(mm(skin.corner - 1.15f))
            Box(Modifier.padding(mm(1.15f)).fillMaxSize().background(skin.face, shape)
                .background(Brush.linearGradient(listOf(Color(0x302F3843), Color(0x38545A62),
                    Color(0x07000000), Color(0x60000000))), shape))
            if (!skin.tablet) Earpiece(GlassDetail(30.5f, 11.6f, 11f, 1.65f), 0f, scale)
            screen(Modifier.offset(mm(skin.screenLeft), mm(skin.screenTop))
                .size(screenSize?.first ?: mm(skin.screenWidth), screenSize?.second ?: mm(skin.screenHeight)))
            HomeButton(Modifier.offset(mm((skin.width - skin.homeDiameter) / 2), mm(skin.homeCenterY - skin.homeDiameter / 2))
                .size(mm(skin.homeDiameter)), skin.case, skin.home, !preview && front, enabled, button, haptic)
        }
        if (!preview && enabled) {
            for (key in shell.keys) {
                if (key.id == GuestButton.POWER && pose.sp > .05f) continue
                if (key.id != GuestButton.POWER && (if (skin.tablet) -pose.sy else pose.sy) < -.05f) continue
                val point = pose.project(key.x, key.y, key.z)
                Box(Modifier.offset(mm(point.x), mm(point.y)).size(if (skin.tablet) 22.dp else mm(5f), if (skin.tablet) 20.dp else mm(7f))
                    .semantics { contentDescription = key.label; role = Role.Button }
                    .testTag(key.tag).held(true, key.id, button, haptic))
            }
        }
    }
}
