package org.un1box.android

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.*

private val straightOn = PhonePose(0f, 0f)
private val pull = CubicBezierEasing(.085f, .34f, .5f, .68f)

/** Owned by the session, so replacing the device view cannot replay a plug event. */
@Composable
internal fun rememberCableTravel(connected: Boolean, fullscreen: Boolean = false): State<Float> {
    val travel = remember { Animatable(0f) }
    LaunchedEffect(connected, fullscreen) {
        val target = if (connected) 1f else 0f
        if (fullscreen) {
            travel.snapTo(target)
            return@LaunchedEffect
        }
        val duration = if (connected) 1460 else 880
        val distance = abs(target - travel.value)
        if (distance > 0f) {
            val easing = if (connected) LinearEasing else pull
            travel.animateTo(target, tween((duration * distance).roundToInt().coerceAtLeast(1), easing = easing))
        }
    }
    return travel.asState()
}

/** Animate in connector space. Only this drawing layer reads the animation clock. */
@Composable
internal fun BoxScope.ChargerCable(travel: State<Float>, lightning: Boolean, skin: DeviceSkin,
                                   scale: Float, pose: PhonePose = straightOn, depth: Float = 0f,
                                   offset: Modifier = Modifier) {
    val cable = remember(lightning) { CableDrawing(lightning) }
    // A downward-facing port is hidden by the case when the top edge turns towards us.
    Box(Modifier.matchParentSize().then(offset).zIndex(if (pose.sp > 0f) 1f else -1f).drawBehind {
        val t = travel.value
        if (t <= 0f || scale <= 0f) return@drawBehind
        val px = scale.dp.toPx()
        val port = center + pose.project(0f, skin.height / 2f, depth) * px
        val canvas = drawContext.canvas.nativeCanvas
        canvas.save()
        canvas.translate(port.x, port.y)
        canvas.scale(px, px)
        cable.draw(canvas, pose, t, (size.height - port.y + 150.dp.toPx()) / px)
        canvas.restore()
    })
}

internal class CableDrawing(private val lightning: Boolean) {
    private val tip = if (lightning) 6.6f else 5.9f
    private val body = if (lightning) 11.6f else 10.2f
    private val width = if (lightning) 5.15f else 12.35f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val path = Path()
    private val matrix = Matrix()
    private val basis = FloatArray(9).apply { this[8] = 1f }
    private val porcelain = LinearGradient(-1f, 0f, 1f, 0f,
        intArrayOf(0xff9ca5af.toInt(), 0xffe6ebf0.toInt(), 0xffffffff.toInt(), 0xffe9eef2.toInt(),
            0xffcbd2d9.toInt(), 0xff919ba8.toInt()),
        floatArrayOf(0f, .045f, .14f, .72f, .92f, 1f), Shader.TileMode.CLAMP)
    private val steel = LinearGradient(-1f, 0f, 1f, 0f,
        intArrayOf(0xff49505a.toInt(), 0xffeff2f5.toInt(), 0xff9299a4.toInt(), 0xff656976.toInt(),
            0xffdadfe5.toInt(), 0xff747c86.toInt()), null, Shader.TileMode.CLAMP)

    private fun phase(t: Float, start: Float, end: Float): Float {
        val u = ((t - start) / (end - start)).coerceIn(0f, 1f)
        return u * u * (3f - 2f * u)
    }

    fun draw(c: Canvas, pose: PhonePose, t: Float, room: Float) {
        // First swing into view, brake just shy of the socket and straighten.
        // The last stroke is axial. Reversing mid-stroke follows the same path.
        if (t <= 0f) return
        val enter = 1f - phase(t, 0f, .27f)
        val rise = 1f - phase(t, .05f, .52f)
        val align = 1f - phase(t, .25f, .58f)
        val push = phase(t, .61f, .74f)
        val sweep = sin(PI.toFloat() * (t / .58f).coerceIn(0f, 1f))
        val gap = (tip + 1.65f) * (1f - push)
        val dx = 14f * align - 4.5f * sweep * sweep
        // Cover a variable distance below the dock before the visible approach.
        // On tall screens the last 23 mm still take the same amount of time.
        val dy = max(room - 23f, 0f) * enter + 23f * rise + gap * pose.cp
        val turn = -19f * align + 8f * sweep * sweep
        val age = (t - .69f).coerceAtLeast(0f)
        // The strain relief stays rigid. The first free section of the wire
        // lags the wrist, then sheds the insertion impulse as a damped wave.
        val wave = 7f * sin(age * 37f) * exp(-age * 13f) * (1f - phase(t, .90f, 1f))
        val bend = 8f * sin(phase(t, .09f, .74f) * PI.toFloat()) + wave
        c.save()
        c.translate(dx, dy)
        c.rotate(turn)
        val neck = body + 6.3f
        // A near end must occlude the section behind it, including the wire
        // when we look down the plug from the front glass.
        if (pose.sp > 0f) {
            blade(c, pose, gap)
            solid(c, pose, 0f, 1.45f, width - .42f, 2.39f, porcelain)
            solid(c, pose, 1.3f, body, width, 2.78f, porcelain)
            solid(c, pose, body - .1f, neck, 2.26f, 2.26f, porcelain)
            wire(c, neck * pose.cp, bend, max(room + 60f, 100f), turn)
        } else {
            wire(c, neck * pose.cp, bend, max(room + 60f, 100f), turn)
            solid(c, pose, body - .1f, neck, 2.26f, 2.26f, porcelain)
            solid(c, pose, 1.3f, body, width, 2.78f, porcelain)
            solid(c, pose, 0f, 1.45f, width - .42f, 2.39f, porcelain)
            blade(c, pose, gap)
        }
        c.restore()
    }

    private fun blade(c: Canvas, pose: PhonePose, gap: Float) {
        val exposed = min(tip, gap)
        if (exposed <= .01f) return
        solid(c, pose, -exposed, .12f, if (lightning) 3.78f else 10.25f,
            if (lightning) .75f else 1.47f, steel)
        if (abs(pose.facing) > .04f) contacts(c, pose, exposed)
    }

    private fun wire(c: Canvas, y: Float, bend: Float, length: Float, turn: Float) {
        path.rewind()
        path.moveTo(0f, y - .12f)
        path.cubicTo(0f, y + 3f, bend * .62f, y + 6f, bend * .68f + 1.2f, y + 14f)
        val endX = sin(turn * PI.toFloat() / 180f) * length
        path.cubicTo(bend * .74f + 2.4f, y + 30f, endX * .7f + 4f, length * .76f, endX, length)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        fun strand(offset: Float, size: Float, colour: Int) {
            paint.strokeWidth = size
            paint.color = colour
            c.save()
            c.translate(offset, 0f)
            c.drawPath(path, paint)
            c.restore()
        }
        strand(.38f, 3.8f, 0x30000000)
        strand(0f, 3.12f, 0xff929daa.toInt())
        strand(-.17f, 2.65f, 0xffc7d0d8.toInt())
        strand(-.39f, 1.96f, 0xffebeff3.toInt())
        strand(-.56f, .83f, 0xfffcfdff.toInt())
        paint.style = Paint.Style.FILL
    }

    // Support points of a rounded connector. The two straight axes project
    // to (cy, sp*sy) and (0, cp). The circular XZ fillet becomes an ellipse.
    // Taking the outermost point for each normal gives one closed convex
    // outline even when the projected width axis turns vertical at 90°.
    private val nx = FloatArray(64) { cos(2 * PI * it / 64).toFloat() }
    private val ny = FloatArray(64) { sin(2 * PI * it / 64).toFloat() }

    private fun outline(p: PhonePose, a: Float, b: Float, half: Float, r: Float) {
        val dx = p.cy * (half - r)
        val dy = p.sp * p.sy * (half - r)
        val ry = r * abs(p.sp)
        path.rewind()
        for (i in nx.indices) {
            val side = if (dx * nx[i] * abs(p.sp) + dy * ny[i] >= 0f) 1f else -1f
            val x = dx * side + r * nx[i]
            val y = dy * side + ry * ny[i] + (if (ny[i] >= 0f) b else a)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
    }

    private fun solid(c: Canvas, p: PhonePose, start: Float, end: Float, half: Float, r: Float, finish: Shader) {
        val a = start * p.cp
        val b = end * p.cp
        val w = abs(p.cy) * (half - r) + r
        if (abs(p.sp) < .001f) {
            path.rewind()
            path.addRect(-w, a, w, b, Path.Direction.CW)
        } else {
            outline(p, a, b, half, r)
        }
        matrix.setScale(w, 1f)
        finish.setLocalMatrix(matrix)
        paint.color = -1
        paint.shader = finish
        c.drawPath(path, paint)
        paint.shader = null
        paint.color = 0x570b1521
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = .105f
        c.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        if (abs(p.sp) >= .001f) {
            val face = if (p.sp > 0f) b else a
            outline(p, face, face, half, r)
            paint.color = if (p.sp > 0f) 0x40142233 else 0x54ffffff
            c.drawPath(path, paint)
        }
    }

    private fun contacts(c: Canvas, p: PhonePose, exposed: Float) {
        val z = (if (lightning) .75f else 1.47f) * sign(p.cy)
        basis[0] = p.cy
        basis[1] = 0f
        basis[2] = p.sy * z
        basis[3] = p.sp * p.sy
        basis[4] = p.cp
        basis[5] = -p.sp * p.cy * z
        matrix.setValues(basis)
        c.save()
        c.concat(matrix)
        c.clipRect(-width, -exposed, width, 0f)
        if (lightning) {
            paint.color = 0xffe7e4dc.toInt()
            c.drawRoundRect(-2.95f, -6.03f, 2.95f, -3.4f, .53f, .53f, paint)
            paint.color = 0xffb69354.toInt()
            repeat(8) {
                val x = (it - 3.5f) * .68f
                c.drawRoundRect(x - .18f, -5.8f, x + .18f, -3.68f, .17f, .17f, paint)
            }
        } else {
            paint.color = 0xff343a46.toInt()
            c.drawRect(-8.6f, -tip, 8.6f, -tip + .38f, paint)
            repeat(4) {
                val x = (if (it < 2) -6.5f else 5.1f) + (it % 2) * 1.4f
                c.drawRoundRect(x, -5f, x + .35f, -2.96f, .16f, .16f, paint)
            }
        }
        c.restore()
    }
}
