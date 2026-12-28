package org.un1box.android

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.remember
import androidx.compose.ui.layout.LayoutCoordinates

/** A worker incarnation owns its SurfaceView/BufferQueue as well as its lease.
 * A mutable engine closure must never hand a retired producer's Surface to the
 * next process before Compose disposes the old View. Same-worker recomposition
 * preserves the View; worker replacement constructs a new one.
 */
@Composable
internal fun WorkerGuestSurface(
    worker: IEngine?, currentWorker: () -> IEngine?, mayClaim: (GuestDisplay) -> Boolean,
    ownerTicket: () -> Long, onError: (String) -> Unit,
    onCreated: (GuestDisplay) -> Unit, onReleased: (GuestDisplay) -> Unit,
    keepScreenOn: Boolean, modifier: Modifier = Modifier, textured: Boolean = false
) {
    val identity = WorkerSurfaceIdentity(worker?.asBinder())
    key(identity, textured) {
        val placement = remember { arrayOfNulls<LayoutCoordinates>(1) }
        val displayModifier = if (textured) modifier.onGloballyPositioned { placement[0] = it } else modifier
        AndroidView(factory = { context ->
            lateinit var view: GuestDisplay
            view = GuestDisplay(context,
                onError = { message -> if (identity.matches(currentWorker()?.asBinder())) onError(message) },
                isActiveOwner = { identity.matches(currentWorker()?.asBinder()) && mayClaim(view) },
                // Cleanup retains A's captured Binder/token after replacement.
                // Admission above cannot attach/touch B from this retired View.
                ownerTicket = ownerTicket, texturePlacement = if (textured) ({ placement[0] }) else null) { worker }
            onCreated(view)
            view
        }, modifier = displayModifier, onReset = null, onRelease = { view ->
            view.retireDisplay()
            onReleased(view)
        }, update = { it.keepScreenOn = keepScreenOn })
    }
}
