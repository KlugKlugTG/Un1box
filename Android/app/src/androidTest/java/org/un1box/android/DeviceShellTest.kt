package org.un1box.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.math.PI
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceShellTest {
    private val center = Offset(400f, 520f)

    private fun render(hw: DeviceHardware, yaw: Float, pitch: Float = 0f): Bitmap {
        val bitmap = Bitmap.createBitmap(800, 1040, Bitmap.Config.ARGB_8888)
        DeviceShell(hw.skin, hw).draw(Canvas(bitmap), center, 4f, PhonePose(yaw, pitch))
        return bitmap
    }

    @Test fun originalPhoneLensIsOnTheViewersLeft() {
        val image = render(DeviceHardware.PHONE, PI.toFloat())
        // Compare the lens with bare aluminium at the mirrored position.
        assertTrue(Color.red(image.getPixel(318, 330)) < 60)
        assertTrue(Color.red(image.getPixel(482, 330)) > 130)
        image.recycle()
    }

    @Test fun noOpenSeamBetweenTheRearPanelAndEdges() {
        for (hw in DeviceHardware.entries) {
            for (yaw in floatArrayOf(PI.toFloat(), 2.2f, -2.2f)) {
                val image = render(hw, yaw, .09f)
                val half = hw.skin.width * 2f * -kotlin.math.cos(yaw)
                for (dx in -half.roundToInt() + 2..half.roundToInt() - 2) {
                    val pixel = image.getPixel(center.x.toInt() + dx, center.y.toInt())
                    assertTrue("${hw.board} at yaw=$yaw, dx=$dx", Color.alpha(pixel) > 160)
                }
                image.recycle()
            }
        }
    }

    @Test fun silverBackFlowsIntoTheSidesWithoutAnInsetOrDarkStripe() {
        val back = render(DeviceHardware.PHONE, PI.toFloat())
        // Clear of the logo and lettering. Check both edges of the old inset.
        for (x in 293..507) {
            val r = Color.red(back.getPixel(x, 520))
            assertTrue("Unexpected 2G back colour at $x: $r", r in 100..208)
            assertTrue(kotlin.math.abs(r - Color.red(back.getPixel(x + 1, 520))) < 12)
        }
        back.recycle()
        val side = render(DeviceHardware.PHONE, (PI / 2).toFloat())
        for (x in 395..415) assertTrue(Color.red(side.getPixel(x, 520)) > 80)
        side.recycle()
    }

    @Test fun upperAntennaBreakClearsMuteSwitch() {
        for (hw in listOf(DeviceHardware.PHONE_4, DeviceHardware.PHONE_5)) {
            val side = render(hw, (PI / 2).toFloat())
            val centerY = center.y + 4f * (checkNotNull(hw.volumeY) - 12.15f)
            // The orange indicator should be uninterrupted through the middle.
            for (dy in -6..6) {
                val pixel = side.getPixel(396, centerY.roundToInt() + dy)
                assertTrue("${hw.board} mute indicator", Color.red(pixel) > Color.blue(pixel) + 60)
            }
            side.recycle()
        }
    }

    @Test fun connectorCoversThePortAtSteepAngles() {
        val image = Bitmap.createBitmap(320, 420, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        canvas.translate(160f, 130f)
        canvas.scale(8f, 8f)
        for (lightning in listOf(false, true)) {
            val cable = CableDrawing(lightning)
            for (yaw in floatArrayOf(0f, 1.53f, (PI / 2).toFloat(), 1.59f, 3.14f)) {
                for (pitch in floatArrayOf(-1.32f, 0f, 1.32f)) {
                    image.eraseColor(Color.TRANSPARENT)
                    val pose = PhonePose(yaw, pitch)
                    cable.draw(canvas, pose, 1f, 80f)
                    val half = if (lightning) 3 else 10
                    // Follow the entire socket, not just its centre. At side-on
                    // yaw and steep pitch the old path left the pins exposed.
                    for (x in -half..half) {
                        val pt = pose.project(x.toFloat(), 2f, 0f)
                        val pixel = image.getPixel((160f + pt.x * 8).roundToInt(), (130f + pt.y * 8).roundToInt())
                        assertTrue("hole at yaw=$yaw pitch=$pitch x=$x", Color.alpha(pixel) > 200)
                    }
                }
            }
        }
        image.recycle()
    }

    @Test fun cableClearsTheSocketBeforeMovingSideways() {
        val bitmap = Bitmap.createBitmap(240, 260, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.translate(120f, 40f)
        canvas.scale(8f, 8f)
        val cable = CableDrawing(false)
        val pose = PhonePose(0f, 0f)
        cable.draw(canvas, pose, .60f, 80f)
        assertEquals(0, Color.alpha(bitmap.getPixel(120, 44)))
        assertTrue(Color.alpha(bitmap.getPixel(120, 68)) > 200)
        bitmap.eraseColor(Color.TRANSPARENT)
        cable.draw(canvas, pose, 1f, 80f)
        assertTrue(Color.alpha(bitmap.getPixel(120, 44)) > 200)
        assertEquals(0, Color.alpha(bitmap.getPixel(120, 32)))
        bitmap.recycle()
    }

    @Test fun hardwareKeysFollowTheBoard() {
        assertNull(DeviceHardware.forBoard("unknown"))
        for (hw in DeviceHardware.entries) {
            assertSame(hw, DeviceHardware.forBoard(hw.board))
            val keys = DeviceShell(hw.skin, hw).keys
            assertEquals(if (hw == DeviceHardware.TOUCH) 1 else 3, keys.size)
            assertTrue(keys.drop(1).all { (it.x > 0) == hw.skin.tablet })
        }
    }
}
