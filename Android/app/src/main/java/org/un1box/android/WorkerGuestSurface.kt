package org.un1box.android

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/** A worker incarnation owns its SurfaceView/BufferQueue (or TextureView/SurfaceTexture) as well as its lease.
 * A mutable engine closure must never hand a retired producer's Surface to the
 * next process before Compose disposes the old View. Same-worker recomposition
 * preserves the View; worker replacement constructs a new one.
 */
@Composable
internal fun WorkerGuestSurface(
    worker: IEngine?, currentWorker: () -> IEngine?, mayClaim: (GuestDisplayHost) -> Boolean,
    ownerTicket: () -> Long, onError: (String) -> Unit,
    onCreated: (GuestDisplayHost) -> Unit, onReleased: (GuestDisplayHost) -> Unit,
    keepScreenOn: Boolean, textured: Boolean = false, modifier: Modifier = Modifier
) {
    val identity = WorkerSurfaceIdentity(worker?.asBinder())
    // The presentation is part of the view's identity: a SurfaceView and a TextureView own different BufferQueues, so
    // switching between them is a new incarnation, lease and all, never a view that changes its mind.
    key(identity, textured) {
        AndroidView(factory = { context ->
            lateinit var view: GuestDisplayHost
            val onSurfaceError = { message: String -> if (identity.matches(currentWorker()?.asBinder())) onError(message) }
            val active = { identity.matches(currentWorker()?.asBinder()) && mayClaim(view) }
            view = if (textured) GuestTextureDisplay(context, onSurfaceError, active, ownerTicket) { worker }
            else GuestDisplay(context, onSurfaceError, active, ownerTicket) { worker }
            // Cleanup retains A's captured Binder/token after replacement.
            // Admission above cannot attach/touch B from this retired View.
            onCreated(view)
            view as View
        }, modifier = modifier, onReset = null, onRelease = { view ->
            (view as GuestDisplayHost).retireDisplay()
            onReleased(view as GuestDisplayHost)
        }, update = { (it as GuestDisplayHost).keepAwake(keepScreenOn) })
    }
}
