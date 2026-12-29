package org.un1box.android

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient

/** Normalised optical stack, shared by the glass face and the rear shell. */
internal class CameraOptics {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val rim = SweepGradient(0f, 0f, intArrayOf(
        0xff666d75.toInt(), 0xff242933.toInt(), 0xff959da4.toInt(), 0xffeef3f6.toInt(),
        0xff777c86.toInt(), 0xff323843.toInt(), 0xff626870.toInt(), 0xffdbe0e6.toInt(),
        0xffffffff.toInt(), 0xff5d6670.toInt(), 0xff20252c.toInt(), 0xff666d75.toInt()), null)
    private val barrel = RadialGradient(0f, 0f, 1f, intArrayOf(
        0xff010205.toInt(), 0xff090b12.toInt(), 0xff252936.toInt(), 0xff090a0d.toInt(),
        0xff060709.toInt(), 0xff20242c.toInt(), 0xff010205.toInt()),
        floatArrayOf(0f, .34f, .48f, .52f, .71f, .79f, 1f), Shader.TileMode.CLAMP)
    private val glass = RadialGradient(.21f, .26f, .78f, intArrayOf(
        0xff010207.toInt(), 0xff03060e.toInt(), 0xff121c2c.toInt(),
        0xff182636.toInt(), 0xff05070d.toInt()),
        floatArrayOf(0f, .38f, .65f, .81f, 1f), Shader.TileMode.CLAMP)
    private val reflection = LinearGradient(-.36f, -.67f, .37f, .64f,
        intArrayOf(0x407697b0, 0x0895cbed, 0x002d415e, 0x15395084, 0x02313b55),
        floatArrayOf(0f, .31f, .32f, .92f, 1f), Shader.TileMode.CLAMP)
    private val reflector = RadialGradient(.07f, .1f, 1f,
        intArrayOf(0xffe3d6af.toInt(), 0xfff0e9ce.toInt(), 0xffb5ada1.toInt(),
            0xffedf0ec.toInt(), 0xff898e91.toInt(), 0xff303336.toInt()),
        floatArrayOf(0f, .3f, .45f, .68f, .8f, 1f), Shader.TileMode.CLAMP)

    private fun Canvas.disc(r: Float, shader: Shader) {
        paint.color = -1
        paint.shader = shader
        drawCircle(0f, 0f, r, paint)
        paint.shader = null
    }

    fun lens(c: Canvas, x: Float, y: Float, radius: Float, pose: PhonePose?,
             metalWidth: Float = 0f) = with(c) {
        val tilt = pose?.sy ?: 0f
        val pitch = pose?.sp ?: 0f
        save()
        translate(x, y)
        scale(radius, radius)
        paint.color = 0xff08090b.toInt()
        drawCircle(0f, 0f, 1f, paint)
        if (metalWidth > 0f) {
            save()
            rotate(tilt * 54f + pitch * 21f)
            disc(.974f, rim)
            restore()
        }
        disc(.975f - metalWidth, barrel)
        // The entrance pupil sits below the cover glass and shifts slightly
        // inside the baffle as the viewing angle changes.
        save()
        translate(-.085f * tilt, .075f * pitch)
        disc(.55f, glass)
        paint.color = 0xff010205.toInt()
        drawCircle(0f, 0f, .285f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = .033f
        paint.color = 0x7271a5c5
        drawArc(-.46f, -.46f, .46f, .46f, 197f + 32f * tilt, 53f, false, paint)
        paint.color = 0x57494691
        drawArc(-.35f, -.35f, .35f, .35f, 32f - 18f * pitch, 72f, false, paint)
        paint.style = Paint.Style.FILL
        restore()
        rotate(tilt * 33f)
        disc(.81f, reflection)
        translate(.23f * tilt, -.19f * pitch)
        rotate(-27f)
        paint.color = 0x866998b8.toInt()
        drawOval(-.19f, -.305f, .04f, -.22f, paint)
        paint.color = 0xc3deefff.toInt()
        drawOval(-.16f, -.294f, -.044f, -.257f, paint)
        restore()
    }

    fun microphone(c: Canvas, x: Float, y: Float, r: Float) = with(c) {
        save()
        translate(x, y)
        scale(r, r)
        disc(1f, rim)
        paint.color = 0xff121419.toInt()
        drawCircle(0f, 0f, .85f, paint)
        paint.color = 0xff51565b.toInt()
        for (row in -2..2) for (col in -2..2) {
            if (row * row + col * col <= 5) drawCircle(col * .31f, row * .31f, .075f, paint)
        }
        restore()
    }

    fun flash(c: Canvas, x: Float, y: Float, r: Float, pose: PhonePose) = with(c) {
        save()
        translate(x, y)
        scale(r, r)
        disc(1f, rim)
        disc(.93f, reflector)
        // Unlit emitter under a ribbed diffuser. Keep the warm tint confined to the die.
        paint.color = 0xffd6c598.toInt()
        drawRoundRect(-.3f, -.28f, .3f, .28f, .06f, .06f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = .028f
        paint.color = 0x55ffffff
        repeat(7) { drawCircle(0f, 0f, .36f + .065f * it, paint) }
        paint.color = 0x8cffffff.toInt()
        paint.strokeWidth = .05f
        drawArc(-.72f, -.72f, .72f, .72f, 185f + pose.sy * 40f, 60f, false, paint)
        paint.style = Paint.Style.FILL
        rotate(pose.sy * 28f)
        disc(.86f, reflection)
        restore()
    }
}
