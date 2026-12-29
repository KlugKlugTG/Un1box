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
