package org.un1box.android

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.os.RemoteException
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView

/** Pointer IDs survive crossing and index changes. Pixel mapping belongs to native domain. */
private const val TEXTURE_TAG = "Un1boxInput"

/**
 * The guest screen presented through a [TextureView] instead of a SurfaceView.
 *
 * A SurfaceView hands its BufferQueue to the system compositor, which is fast and completely opaque to the app: the
 * view cannot be rotated, skewed or faded with its neighbours, because its pixels are not drawn by the app at all.
 * That is why the 3D body could not keep a screen on its glass. A TextureView receives the same buffers as a texture
 * and *is* drawn by the app, so Compose can put it on the model's glass and turn it with the glass.
 *
 * It speaks exactly the protocol [GuestDisplay] speaks -- one display lease, one active owner, contacts that do not
 * survive a surface, admission checked by the worker -- against a SurfaceTexture instead of a SurfaceHolder. The
 * SurfaceView class is pinned by GuestDisplayAdmissionTest's reflection, so this one carries its own copy of that
 * protocol rather than bending the tested class: any change to the admission rules belongs in both files.
 */
internal class GuestTextureDisplay(
    context: Context,
    private val onError: (String) -> Unit = {},
    private val isActiveOwner: () -> Boolean = { true },
    private val ownerTicket: () -> Long = { 1L },
    private val engine: () -> IEngine?,
) : TextureView(context), TextureView.SurfaceTextureListener, GuestDisplayHost {
    // A newly created view cannot continue contacts owned by the previous Surface.
    private var rejectedGesture = true
    private val lease = WorkerDisplayLease()
    private var leasedWorker: IEngine? = null
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var forwardedBatches = 0L
    private var rejectedBatches = 0L
    private var cancellationRequests = 0L
    private var suppressedContinuations = 0L
    private var inputGeneration = 0L
    private var expectedCancellationBatches = 0L
    private val contactIds = mutableSetOf<Int>()
    private val idsScratch = Array(9) { IntArray(it) }
    private val phasesScratch = Array(9) { IntArray(it) }
    private val xyScratch = Array(9) { FloatArray(it * 2) }
    /** The surface the worker draws into, made from the view's own SurfaceTexture. */
    private var windowSurface: Surface? = null

    init {
        contentDescription = "Guest display"
        surfaceTextureListener = this
        isFocusable = true
    }

    override fun inputObservations(): Bundle = Bundle().apply {
        putLong("forwardedBatches", forwardedBatches)
        putLong("rejectedBatches", rejectedBatches)
        putLong("cancellationRequests", cancellationRequests)
        putLong("suppressedContinuations", suppressedContinuations)
        putLong("inputGeneration", inputGeneration)
        putLong("expectedCancellationBatches", expectedCancellationBatches)
        putIntArray("androidContactIds", contactIds.toIntArray().sortedArray())
        putBoolean("awaitingNewDown", rejectedGesture)
    }

    private fun ownedWorker(): Pair<IEngine, Long>? {
        val worker = leasedWorker ?: return null
        val current = engine() ?: return null
        val token = lease.forWorker(current.asBinder())
        if (token == 0L || current.asBinder() !== worker.asBinder()) return null
        return worker to token
    }

    private fun dropLocalGesture() { rejectedGesture = true; contactIds.clear(); inputGeneration = 0L }

    private fun cancelGesture(releaseWorkerInput: Boolean = true) {
        dropLocalGesture()
        if (releaseWorkerInput) ownedWorker()?.let { (worker, token) ->
            try { cancellationRequests++; worker.cancelDisplayInput(token) } catch (_: RemoteException) { lease.clear() }
        }
    }

    /** Only an explicit current foreground/focused owner can acquire a lease. */
    override fun attachActiveSurface() {
        if (!isActiveOwner() || !hasWindowFocus()) return
        val worker = engine() ?: return
        try {
            val ticket = ownerTicket()
            var token = lease.forOwner(worker.asBinder(), ticket)
            if (token == 0L) {
                releaseOwnedSurface()
                dropLocalGesture()
                token = worker.claimDisplay()
                if (token <= 0) { onError("Guest display ownership was not admitted"); return }
                leasedWorker = worker; lease.bind(worker.asBinder(), token, ticket)
            }
            val surface = windowSurface ?: return // Authority survives Surface loss.
            if (!surface.isValid) return
            val error = worker.attachDisplay(token, surface)
            if (error.isNotEmpty()) { dropLocalGesture(); onError(error) }
        } catch (failure: RemoteException) {
            dropLocalGesture(); lease.clear(); onError("Guest worker unavailable; display was detached")
        }
    }

    private fun releaseOwnedSurface() {
        dropLocalGesture()
        ownedWorker()?.let { (worker, token) -> try { worker.releaseDisplay(token) } catch (_: RemoteException) { } }
        leasedWorker = null; lease.clear()
    }

    /** A late old Activity stop cannot pause the new native owner. */
    override fun backgroundOwnedDisplay() {
        dropLocalGesture()
        ownedWorker()?.let { (worker, token) -> try { worker.backgroundDisplay(token) } catch (_: RemoteException) { } }
        releaseOwnedSurface()
    }

    override fun retireDisplay() = releaseOwnedSurface()
    override fun cancelOwnedGesture() = cancelGesture()
    override fun keepAwake(on: Boolean) { keepScreenOn = on }

    // ---- the surface, as a texture ----

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        windowSurface?.release()
        windowSurface = Surface(texture)
        surfaceWidth = width
        surfaceHeight = height
        attachActiveSurface()
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
        if (surfaceWidth > 0 && surfaceHeight > 0 && (surfaceWidth != width || surfaceHeight != height))
            cancelGesture(releaseWorkerInput = contactIds.isNotEmpty())
        surfaceWidth = width
        surfaceHeight = height
        attachActiveSurface()
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        dropLocalGesture()
        ownedWorker()?.let { (worker, token) -> try { worker.detachDisplay(token) } catch (_: RemoteException) { } }
        windowSurface?.release()
        windowSurface = null
        return true
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) cancelGesture() else attachActiveSurface()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isActiveOwner() || ownedWorker() == null) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) android.util.Log.w(TEXTURE_TAG, "touch dropped: owner=${isActiveOwner()} worker=${ownedWorker() != null}")
            dropLocalGesture(); suppressedContinuations++; return true
        }
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) { cancelGesture(); return true }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val (worker, token) = ownedWorker() ?: return true
            inputGeneration = try { worker.displayInputGeneration(token) } catch (_: RemoteException) { 0L }
            if (inputGeneration <= 0L) { android.util.Log.w(TEXTURE_TAG, "touch dropped: no input generation"); dropLocalGesture(); suppressedContinuations++; return true }
            rejectedGesture = false
        }
        if (rejectedGesture) { suppressedContinuations++; return true }
        val count = event.pointerCount
        if (count > 8) { cancelGesture(); return true }
        val action = event.actionMasked
        if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_POINTER_DOWN &&
            action != MotionEvent.ACTION_MOVE && action != MotionEvent.ACTION_UP &&
            action != MotionEvent.ACTION_POINTER_UP) return true
        val ids = idsScratch[count]
        val phases = phasesScratch[count]
        val xy = xyScratch[count]
        for (index in 0 until count) {
            ids[index] = event.getPointerId(index)
            phases[index] = 1
            xy[index * 2] = event.getX(index)
            xy[index * 2 + 1] = event.getY(index)
        }
        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> phases[event.actionIndex] = 0
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> phases[event.actionIndex] = 2
        }
        ownedWorker()?.let { (worker, token) ->
            // Preserve the source time; the dedicated worker orders millisecond ties across Views.
            val admission = try { worker.touchDisplay(token, inputGeneration, event.eventTime * 1_000_000, ids, phases, xy, width, height, display?.rotation?.times(90) ?: 0) }
                catch (_: RemoteException) { "Guest worker unavailable; input was cancelled" }
            forwardedBatches++
            if (DisplayInputAdmission.isCancellation(admission)) { android.util.Log.i(TEXTURE_TAG, "gesture cancelled: $admission"); expectedCancellationBatches++; dropLocalGesture() }
            else if (admission.isNotEmpty()) { android.util.Log.w(TEXTURE_TAG, "touch rejected: $admission"); rejectedBatches++; dropLocalGesture(); onError(admission) }
            else {
                for (index in ids.indices) {
                    if (phases[index] == 2) contactIds.remove(ids[index]) else contactIds.add(ids[index])
                }
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_UP) { rejectedGesture = true; performClick() }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
