package org.un1box.android

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/** Camera2 callbacks belong to one request, including during a sensor switch. */
internal class CameraCapture(context: Context, private val correction: Int) {
    private val manager = context.getSystemService(CameraManager::class.java)
    private val worker = HandlerThread("guest-camera").apply { start() }
    private val handler = Handler(worker.looper)
    private val epoch = AtomicInteger()
    private var requested: Int? = null
    private var disposed = false
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var lastFrame = 0L

    @Volatile var status = "Waiting for an iOS app to use the camera"
        private set

    @Synchronized
    fun request(sensor: Int?) {
        if (disposed || requested == sensor) return
        requested = sensor
        val ticket = epoch.incrementAndGet()
        handler.post {
            if (!current(ticket)) return@post
            release()
            Native.cameraFlush()
            if (sensor == null) status = "Waiting for an iOS app to use the camera"
            else open(ticket, sensor)
        }
    }

    @Synchronized
    fun close() {
        if (disposed) return
        disposed = true
        epoch.incrementAndGet()
        handler.post {
            release()
            Native.cameraFlush()
            worker.quitSafely()
        }
    }

    private fun current(ticket: Int) = epoch.get() == ticket

    @SuppressLint("MissingPermission")
    private fun open(ticket: Int, sensor: Int) {
        val cameras = manager ?: run {
            status = "Android camera service unavailable"
            return
        }
        val facing = if (sensor == Native.CAMERA_FRONT) CameraCharacteristics.LENS_FACING_FRONT
            else CameraCharacteristics.LENS_FACING_BACK
        val choice = runCatching {
            cameras.cameraIdList.asSequence()
                .map { it to cameras.getCameraCharacteristics(it) }
                .firstOrNull { it.second.get(CameraCharacteristics.LENS_FACING) == facing }
        }.getOrNull()
        if (choice == null) {
            status = "Requested camera unavailable"
            return
        }
        val (id, characteristics) = choice
        val sizes = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.YUV_420_888).orEmpty()
            .filter { it.width in 16..1280 && it.height in 16..960 && it.width % 2 == 0 && it.height % 2 == 0 }
            .sortedWith(compareBy<Size> { abs(it.width.toDouble() / it.height - 4.0 / 3) }
                .thenBy { abs(it.width * it.height - 640 * 480) })
        val nativeRotation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val rotation = Math.floorMod(nativeRotation - 90 + correction, 360)
        status = "Opening Android camera"
        try {
            cameras.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(opened: CameraDevice) {
                    if (!current(ticket)) {
                        opened.close()
                        return
                    }
                    device = opened
                    configure(ticket, opened, sizes.take(3), sensor, rotation)
                }

                override fun onDisconnected(opened: CameraDevice) = failed(opened, "Android camera disconnected")
                override fun onError(opened: CameraDevice, error: Int) = failed(opened, "Android camera error ($error)")

                private fun failed(opened: CameraDevice, message: String) {
                    opened.close()
                    if (current(ticket)) {
                        release()
                        status = message
                    }
                }
            }, handler)
        } catch (_: Exception) {
            if (current(ticket)) status = "Android camera could not open"
        }
    }

    private fun configure(ticket: Int, opened: CameraDevice, sizes: List<Size>, sensor: Int, rotation: Int) {
        val size = sizes.firstOrNull() ?: run {
            release()
            status = "Android refused the camera stream"
            return
        }
        fun nextSize() {
            reader?.close()
            reader = null
            if (current(ticket) && device === opened) configure(ticket, opened, sizes.drop(1), sensor, rotation)
        }
        try {
            val target = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 3)
            reader = target
            target.setOnImageAvailableListener({ source ->
                val image = runCatching { source.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                image.use {
                    if (current(ticket) && reader === target) deliver(it, sensor, rotation)
                }
            }, handler)
            val request = opened.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(target.surface)
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            }.build()
            opened.createCaptureSession(listOf(target.surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(ready: CameraCaptureSession) {
                    if (!current(ticket) || device !== opened || reader !== target) {
                        ready.close()
                        return
                    }
                    try {
                        ready.setRepeatingRequest(request, null, handler)
                        session = ready
                    } catch (_: Exception) {
                        ready.close()
                        nextSize()
                    }
                }

                override fun onConfigureFailed(ready: CameraCaptureSession) {
                    ready.close()
                    if (current(ticket) && reader === target) nextSize()
                }
            }, handler)
        } catch (_: Exception) {
            nextSize()
        }
    }

    private fun deliver(image: Image, sensor: Int, rotation: Int) {
        val now = System.nanoTime()
        if (now - lastFrame < 66_666_667L) return
        lastFrame = now
        val crop = image.cropRect
        val left = (crop.left + 1) and -2
        val top = (crop.top + 1) and -2
        val width = (crop.right - left) and -2
        val height = (crop.bottom - top) and -2
        if (width < 16 || height < 16 || image.planes.size != 3) return
        val planes = image.planes
        fun slice(plane: Image.Plane, x: Int, y: Int): ByteBuffer? {
            val buffer = plane.buffer.duplicate()
            val offset = y.toLong() * plane.rowStride + x.toLong() * plane.pixelStride
            if (offset < 0 || offset >= buffer.remaining()) return null
            buffer.position(buffer.position() + offset.toInt())
            return buffer.slice()
        }
        val y = slice(planes[0], left, top) ?: return
        val u = slice(planes[1], left / 2, top / 2) ?: return
        val v = slice(planes[2], left / 2, top / 2) ?: return
        val result = Native.cameraFrame(y, planes[0].rowStride, planes[0].pixelStride,
            u, planes[1].rowStride, planes[1].pixelStride, v, planes[2].rowStride, planes[2].pixelStride,
            width, height, sensor, rotation)
        if (result > 0) status = if (sensor == Native.CAMERA_FRONT) "Front camera streaming" else "Back camera streaming"
        if (result < 0) status = "Camera frame rejected (" + -result + ")"
    }

    private fun release() {
        session?.close()
        device?.close()
        reader?.close()
        session = null
        device = null
        reader = null
        lastFrame = 0L
    }
}

internal val experimentalCameraBoards = setOf("n81ap", "n90ap")
