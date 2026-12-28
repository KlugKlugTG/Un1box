package org.un1box.android

import android.graphics.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import kotlin.math.*

/**
 * A1203, 61 × 115 × 11.6 mm. Sections run from the rolled chrome lip to
 * the flat of the aluminium back. The two extra vertices on each long
 * edge keep the antenna seam continuous around the radiused shoulder.
 * Reference: https://www.ifixit.com/Device/iPhone_1st_Generation
 */
internal class DeviceShell(skin: DeviceSkin) {
    private val tablet = skin.tablet
    private val halfWidth = skin.width / 2
    private val halfHeight = skin.height / 2
    private val radius = skin.corner
    val frontDepth = if (tablet) 6.7f else 5.8f
    data class Key(val id: Int, val label: String, val tag: String, val x: Float, val y: Float, val z: Float)
    val keys = if (tablet) listOf(
        Key(GuestButton.POWER, "Sleep/Wake", "device_sleep_wake", 69.15f, -121.8f, 2f),
        Key(GuestButton.VOLUME_UP, "Volume up", "device_volume_up", 95.2f, -70.4f, 2f),
        Key(GuestButton.VOLUME_DOWN, "Volume down", "device_volume_down", 95.2f, -58.4f, 2f)
    ) else listOf(
        Key(GuestButton.POWER, "Sleep/Wake", "device_sleep_wake", 15.5f, -58f, 1f),
        Key(GuestButton.VOLUME_UP, "Volume up", "device_volume_up", -31f, -32f, 1f),
        Key(GuestButton.VOLUME_DOWN, "Volume down", "device_volume_down", -31f, -22f, 1f)
    )
    private val aluminium = if (skin.case == CaseColour.ORIGINAL) 0xffc7cacf.toInt() else skin.rim[1].toArgb()
    private val chrome = if (skin.case == CaseColour.ORIGINAL) 0xffe6ebf2.toInt() else skin.rim.first().toArgb()
    private val black = 0xff17191d.toInt()
    private val ink = 0xff37393c.toInt()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val matrix = Matrix()
    private val values = FloatArray(9)
    private class Vertex(val x: Float, val y: Float, val z: Float) {
        var point = Offset.Zero
    }
    private fun section(inset: Float, depth: Float) = buildList {
        val r = radius - inset
        repeat(4) { corner ->
            val x = (halfWidth - radius) * (if (corner == 0 || corner == 3) 1f else -1f)
            val y = (halfHeight - radius) * (if (corner < 2) 1f else -1f)
            if (!tablet && (corner == 0 || corner == 2)) {
                val edge = x + sign(x) * r
                add(Vertex(edge, 35.5f, depth))
            }
            for (step in 0..12) {
                val a = (corner + step / 12f) * PI.toFloat() / 2
                add(Vertex(x + r * cos(a), y + r * sin(a), depth))
            }
        }
    }
    // A1219 Wi-Fi, 189.7 × 242.8 × 13.4 mm. The aluminium shoulder
    // rolls into a shallow back, with no camera or antenna insert.
    // https://www.ifixit.com/Teardown/iPad+Wi-Fi+Teardown/2183
    private val sections = if (tablet) buildList {
        add(section(1.25f, frontDepth))
        add(section(.93f, 6.68f))
        add(section(.32f, 6.4f))
        add(section(0f, 5.9f))
        add(section(0f, -1.2f))
        for (i in 1..16) {
            val a = i * PI.toFloat() / 32
            add(section(11f * (1 - cos(a)), -1.2f - 5.5f * sin(a)))
        }
    } else buildList {
        add(section(1.23f, 5.8f))
        add(section(.95f, 5.79f))
        add(section(.48f, 5.58f))
        add(section(.16f, 5.22f))
        add(section(0f, 4.65f))
        add(section(0f, 3.35f))
        add(section(.03f, 3.19f))
        add(section(.03f, .8f))
        for (i in 1..12) {
            val a = i * PI.toFloat() / 24
            add(section(.03f + 6.6f * (1 - cos(a)), .8f - 6.6f * sin(a)))
        }
    }

    private fun shade(base: Int, factor: Float): Int {
        fun channel(value: Int) = (value * factor).roundToInt().coerceIn(0, 255)
        return Color.rgb(channel(Color.red(base)), channel(Color.green(base)), channel(Color.blue(base)))
    }

    fun draw(canvas: Canvas, center: Offset, px: Float, pose: PhonePose) {
        canvas.save()
        canvas.translate(center.x, center.y)
        canvas.scale(px, px)
        // Raised switches are silhouetted even when the tangent plane
        // itself is edge-on. The hull occludes their far edges.
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 1.25f
        paint.color = black
        fun raised(x: Float, y: Float, dx: Float, dy: Float) {
            val a = pose.project(x, y, 1f)
            val b = pose.project(x + dx, y + dy, 1f)
            canvas.drawLine(a.x, a.y, b.x, b.y, paint)
        }
        if (tablet) {
            raised(95f, -94f, 0f, 8f)
            raised(95f, -76f, 0f, 23f)
            raised(63.2f, -121.6f, 12f, 0f)
        } else {
            raised(-30.6f, -46.4f, 0f, 4.8f)
            raised(-30.6f, -36.4f, 0f, 18.8f)
            raised(10.6f, -57.7f, 9.8f, 0f)
        }
        for (ring in sections) for (v in ring) v.point = pose.project(v.x, v.y, v.z)
        // The hull is convex. Rejecting away-facing quads gives the visible
        // surface without a depth buffer, including at the exact side view.
        paint.style = Paint.Style.FILL_AND_STROKE
        paint.strokeWidth = .85f / px
        paint.strokeJoin = Paint.Join.ROUND
        for (i in 0 until sections.lastIndex) {
            val ring = sections[i]
            val next = sections[i + 1]
            for (j in ring.indices) {
                val k = (j + 1) % ring.size
                val a = ring[j]
                val b = ring[k]
                val c = next[k]
                val d = next[j]
                val u = b.point - a.point
                val v = d.point - a.point
                // Clockwise in Android's Y-down plane, advancing from
                // glass to back. On the right edge u points down and
                // the visible lip extends right, so the cross is negative.
                if (u.x * v.y - u.y * v.x >= 0f) continue
                val nx = (b.y - a.y) * (a.z - d.z)
                val ny = (a.x - b.x) * (a.z - d.z)
                val nz = (b.y - a.y) * (d.x - a.x) - (b.x - a.x) * (d.y - a.y)
                val normal = pose.project(nx, ny, nz) / sqrt(nx * nx + ny * ny + nz * nz)
                val light = -.34f * normal.x - .52f * normal.y
                val band = exp(-85f * (light - .16f).pow(2))
                val antenna = (a.y + b.y) / 2 > 35.5f
                paint.color = when {
                    tablet && i == 0 -> ink
                    tablet -> shade(aluminium, .89f + light * .38f + .12f * band)
                    i == 0 || i == 5 -> ink
                    i < 5 -> shade(chrome, .65f + light * .58f + .56f * band + .24f * sin(18f * light))
                    antenna -> shade(black, 1.12f + light + .58f * band)
                    else -> shade(aluminium, .85f + light * .46f + .1f * band)
                }
                path.rewind()
                path.moveTo(a.point.x, a.point.y)
                path.lineTo(b.point.x, b.point.y)
                path.lineTo(c.point.x, c.point.y)
                path.lineTo(d.point.x, d.point.y)
                path.close()
                canvas.drawPath(path, paint)
            }
        }
        paint.style = Paint.Style.FILL
        // Draw fittings in local tangent planes. Each basis includes the
        // same rotation and depth as the vertex positions above.
        fun plane(origin: Offset, u: Offset, v: Offset, draw: Canvas.() -> Unit) {
            values[0] = u.x; values[1] = v.x; values[2] = origin.x
            values[3] = u.y; values[4] = v.y; values[5] = origin.y
            values[8] = 1f
            matrix.setValues(values)
            canvas.save()
            canvas.concat(matrix)
            draw.invoke(canvas)
            canvas.restore()
        }
        val x = pose.project(1f, 0f, 0f)
        val y = pose.project(0f, 1f, 0f)
        val z = pose.project(0f, 0f, 1f)
        if (tablet) {
            if (pose.facing < 0f) plane(z * -frontDepth, -x, y) { tabletRear(pose) }
            if (pose.sy < 0f) plane(x * halfWidth, z, y) {
                pill(.1f, -95f, 4.3f, -85f, black)
                pill(.6f, -94f, 3.8f, -89f, ink)
                pill(.5f, -88f, 3.4f, -86f, 0xffe26b31.toInt())
                pill(-.2f, -76.4f, 4.4f, -52.4f, black)
                pill(.3f, -76f, 3.9f, -64.6f, ink)
                pill(.3f, -64.2f, 3.9f, -52.8f, ink)
            }
            if (pose.sp < 0f) plane(y * -halfHeight, x, z) {
                dot(-72f, 2f, 2.7f, ink)
                dot(-72f, 2f, 2f, Color.BLACK)
                dot(-63f, 2f, .65f, black)
                pill(62.65f, 0f, 75.65f, 4.2f, black)
            }
            if (pose.sp > 0f) plane(y * halfHeight, x, z) {
                pill(-11.5f, -.6f, 11.5f, 4.5f, ink)
                pill(-11f, -.2f, 11f, 4.1f, Color.BLACK)
                pill(-9.5f, .6f, 9.5f, 1.5f, aluminium)
                for (i in 0..2) {
                    val left = 43f + i * 11f
                    pill(left, .5f, left + 9.8f, 3.6f, ink)
                    for (j in 0..8) dot(left + .9f + j, 2f, .38f, Color.BLACK)
                }
            }
            canvas.restore()
            return
        }
        if (pose.facing < 0f) plane(z * -5.8f, -x, y) { rear(pose) }
        if (pose.sy > 0f) plane(x * -30.5f, z, y) {
            pill(-1f, -47f, 3.4f, -41f, black)
            pill(.1f, -46.6f, 3f, -41.4f, ink)
            pill(-.75f, -37f, 3f, -17f, Color.BLACK)
            pill(-.45f, -36.7f, 2.7f, -17.3f, ink)
            pill(.1f, -36f, .45f, -18f, 0xff66696f.toInt())
        }
        if (pose.sp < 0f) plane(y * -57.5f, x, z) {
            dot(-18.5f, .75f, 2.75f, ink)
            dot(-18.5f, .75f, 2.25f, Color.BLACK)
            pill(-9f, -.8f, 9f, 2.8f, ink)
            pill(-8.8f, -.6f, 8.8f, 2.6f, aluminium)
            dot(-7.3f, 1f, .55f, black)
            pill(10f, -.7f, 21f, 3f, black)
        }
        if (pose.sp > 0f) plane(y * 57.5f, x, z) {
            pill(-11f, -1.6f, 11f, 3.3f, aluminium)
            pill(-10.65f, -1.25f, 10.65f, 3f, Color.BLACK)
            pill(-9f, -.5f, 9f, .45f, ink)
            for (side in listOf(-1, 1)) for (col in 0..6) for (row in 0..2)
                dot(side * (13f + col * 1.25f), -.35f + row * 1.15f, .43f, Color.BLACK)
        }
        canvas.restore()
    }

    private fun Canvas.pill(l: Float, t: Float, r: Float, b: Float, color: Int) {
        paint.color = color
        val radius = min(r - l, b - t) * .44f
        drawRoundRect(l, t, r, b, radius, radius, paint)
    }
    private fun Canvas.dot(x: Float, y: Float, r: Float, color: Int) {
        paint.color = color
        drawCircle(x, y, r, paint)
    }

    // Build outlines at a fixed, large em size. Measuring at 1–5 px
    // quantizes glyph advances before the canvas applies its mm scale.
    private fun engraving(text: String, em: Float, baseline: Float, maxWidth: Float): Path {
        val font = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textSize = 128f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            hinting = Paint.HINTING_OFF
        }
        val width = font.measureText(text)
        val factor = min(em / font.textSize, maxWidth / width)
        return Path().apply {
            font.getTextPath(text, 0, text.length, -width / 2f, 0f, this)
            transform(Matrix().apply {
                setScale(factor, factor)
                postTranslate(0f, baseline)
            })
        }
    }

    private val wordmark = engraving("iPhone", 4.8f, 17f, 16f)
    private val capacity = engraving("8GB", 2.2f, 21f, 5.4f)
    private val originLine = engraving("Designed by Apple in California   Assembled in China", 1.32f, 26f, 39f)
    private val modelLine = engraving("Model No. A1203   FCC ID: BCGA1203   IC: 579C-A1203", 1.32f, 27.85f, 39f)

    private fun Canvas.appleMark() {
        paint.color = black
        path.rewind()
        path.moveTo(0f, -28f)
        path.cubicTo(-8f, -32f, -9f, -22f, -4f, -17f)
        path.cubicTo(-2.6f, -15.5f, -1f, -18.3f, 1.5f, -17f)
        path.cubicTo(4f, -15.8f, 5f, -17.7f, 6.5f, -21f)
        path.cubicTo(3f, -22.4f, 3.6f, -26f, 6f, -27f)
        path.cubicTo(4f, -30f, 2f, -29f, 0f, -28f)
        path.moveTo(0f, -29f)
        path.cubicTo(-.2f, -31f, 1.6f, -33f, 3.4f, -33f)
        path.cubicTo(3.4f, -31f, 2f, -29f, 0f, -29f)
        drawPath(path, paint)
    }

    private val tabletName by lazy { engraving("iPad", 9.2f, 82f, 26f) }
    private val tabletCapacity by lazy { engraving("16GB", 3.7f, 89f, 11f) }
    private val tabletOrigin by lazy { engraving("Designed by Apple in California   Assembled in China", 2f, 96f, 65f) }
    private val tabletModel by lazy { engraving("Model A1219   FCC ID: BCG-E2381A   IC: 579C-E2381A", 2f, 99f, 65f) }

    private fun Canvas.tabletRear(pose: PhonePose) {
        val light = .94f + .09f * pose.sy
        paint.shader = LinearGradient(-85f, -110f, 80f, 110f,
            shade(aluminium, light + .12f), shade(aluminium, light - .12f), Shader.TileMode.CLAMP)
        drawRoundRect(-84f, -110.55f, 84f, 110.55f, 2f, 2f, paint)
        paint.shader = null
        save()
        scale(2.35f, 2.35f)
        translate(0f, 24.7f)
        appleMark()
        restore()
        drawPath(tabletName, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = .32f
        drawRoundRect(-6.5f, 84.6f, 6.5f, 90.7f, 1.1f, 1.1f, paint)
        paint.style = Paint.Style.FILL
        drawPath(tabletCapacity, paint)
        paint.color = ink
        drawPath(tabletOrigin, paint)
        drawPath(tabletModel, paint)
    }

    private fun Canvas.rear(pose: PhonePose) {
        val sheen = .91f + .12f * pose.sy
        paint.shader = LinearGradient(-25f, -40f, 22f, 45f, shade(aluminium, sheen + .16f),
            shade(aluminium, sheen - .13f), Shader.TileMode.CLAMP)
        drawRoundRect(-23.95f, -50.95f, 23.95f, 50.95f, 2.9f, 2.9f, paint)
        paint.shader = null
        paint.color = black
        drawRoundRect(-23.95f, 35.5f, 23.95f, 50.95f, 2.9f, 2.9f, paint)
        drawRect(-23.95f, 35.5f, 23.95f, 39f, paint)
        dot(20f, -47f, 3.1f, ink)
        dot(20f, -47f, 2.8f, Color.LTGRAY)
        dot(20f, -47f, 2.4f, Color.BLACK)
        dot(20f, -47f, 1.5f, 0xff202c40.toInt())
        dot(19.45f, -47.55f, .43f, 0xff899db6.toInt())
        appleMark()
        drawPath(wordmark, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = .17f
        drawRoundRect(-3.3f, 18.6f, 3.3f, 21.7f, .65f, .65f, paint)
        paint.style = Paint.Style.FILL
        drawPath(capacity, paint)
        paint.color = ink
        drawPath(originLine, paint)
        drawPath(modelLine, paint)
    }
}
