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
    hardware: DeviceHardware, skin: DeviceSkin, scale: Float, screenSize: Pair<Dp, Dp>?, modifier: Modifier,
    preview: Boolean = false, enabled: Boolean = false,
    button: (Int, Boolean) -> Unit = { _, _ -> }, haptic: () -> Unit = {},
    screen: @Composable (Modifier) -> Unit
) {
    var angles by remember(hardware) { mutableStateOf(if (preview) Offset(.49f, -.19f) else Offset.Zero) }
    val pose = remember(angles) { PhonePose(angles.x, angles.y) }
    val shell = remember(hardware, skin) { DeviceShell(skin, hardware) }
    fun mm(n: Float) = (n * scale).dp
    val front = pose.facing > .006f
    Box(modifier.fillMaxSize().testTag("model_${hardware.board}"), contentAlignment = Alignment.Center) {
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
            val shape = RoundedCornerShape(mm(skin.corner - hardware.lip + .08f))
            Box(Modifier.padding(mm(hardware.lip - .08f)).fillMaxSize().background(skin.front, shape)
                .background(Brush.linearGradient(listOf(Color(0x302F3843), Color(0x38545A62),
                    Color(0x07000000), Color(0x60000000))), shape))
            skin.earpiece?.let { Earpiece(it, 0f, scale) }
            skin.frontCamera?.let { FrontCamera(it, 0f, scale) }
            if (hardware == DeviceHardware.PAD || hardware == DeviceHardware.PHONE_4) {
                val sensorX = if (skin.tablet) skin.width / 2 else skin.width / 2 + 8.5f
                Box(Modifier.offset(mm(sensorX - .65f), mm(if (skin.tablet) 9f else 8.1f))
                    .size(mm(1.3f)).background(Color(0xff1a1b22), RoundedCornerShape(50)))
            }
            Box(Modifier.offset(mm(skin.screenLeft - .22f), mm(skin.screenTop - .22f))
                .size((screenSize?.first ?: mm(skin.screenWidth)) + mm(.44f),
                    (screenSize?.second ?: mm(skin.screenHeight)) + mm(.44f))
                .background(Color(0xff28292a), RoundedCornerShape(mm(.28f))))
            screen(Modifier.offset(mm(skin.screenLeft), mm(skin.screenTop))
                .size(screenSize?.first ?: mm(skin.screenWidth), screenSize?.second ?: mm(skin.screenHeight)))
            // The broad studio reflection tracks the glass, including the
            // live panel. No pointer handler sits above the guest.
            Box(Modifier.padding(mm(hardware.lip)).fillMaxSize().drawBehind {
                val x = size.width * (.3f + pose.sy * .92f)
                val width = size.width * .55f
                drawRoundRect(Brush.linearGradient(
                    0f to Color.Transparent, .46f to Color.White.copy(alpha = .035f + .055f * abs(pose.sy)),
                    .51f to Color.White.copy(alpha = .012f), 1f to Color.Transparent,
                    start = Offset(x - width, 0f), end = Offset(x + width, width * .78f)),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(mm(skin.corner - hardware.lip).toPx()))
            })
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
