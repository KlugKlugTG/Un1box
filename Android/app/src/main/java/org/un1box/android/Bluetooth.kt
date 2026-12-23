package org.un1box.android

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * What the phone's own Bluetooth radio can see, for Settings › Bluetooth.
 *
 * The point is a file that has nowhere else to go: an .itbase a person wants on a laptop whose cable is
 * in another room, a screenshot, a log. The radio pairs with what is near, and the file itself travels
 * through Android's own Bluetooth share — this class only finds devices, pairs and hands the file to that
 * share, so nothing here invents a transport (and nothing leaves the phone through Un1box's own code).
 *
 * Permissions are the modern ones: BLUETOOTH_SCAN (never for location) and BLUETOOTH_CONNECT on Android 12
 * and later, and location on the versions before, which is what a discovery scan needed then.
 *
 * Two sweeps run together, because either one alone leaves the list empty too often: classic discovery
 * (`startDiscovery`) lists phones, computers and headsets that are in discoverable mode, and a Bluetooth LE
 * scan hears everything that advertises at all, which most laptops do whether or not anyone opened their
 * Bluetooth settings.
 */
internal class BluetoothRadio(context: Context) {
    private val app = context.applicationContext
    private val manager = app.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? get() = manager?.adapter

    /** A phone without a radio at all: the screen says so instead of offering a switch that cannot work. */
    val supported: Boolean get() = adapter != null
    var enabled by mutableStateOf(false); private set
    var scanning by mutableStateOf(false); private set
    /** The Bluetooth permissions this Android version asks for, and whether they are granted. */
    var permitted by mutableStateOf(false); private set
    var devices by mutableStateOf<List<NearbyDevice>>(emptyList()); private set
    /** One line of state for the screen: why nothing is happening, or what just happened. */
    var message by mutableStateOf(""); private set

    private var attached = false
    private val main = Handler(Looper.getMainLooper())

    /**
     * Ends a scan that the system never announced the end of. Discovery normally finishes itself in about
     * twelve seconds; this is what keeps the page honest if that broadcast is late or missing.
     */
    private val scanTimeout = Runnable {
        if (scanning) {
            runCatching { adapter?.cancelDiscovery() }
            runCatching { adapter?.bluetoothLeScanner?.stopScan(leCallback) }
            scanning = false
            if (devices.isEmpty()) message = "Nothing answered. Make sure the other device is discoverable, then scan again."
        }
    }

    /**
     * The modern half of the sweep. Classic discovery only lists what is in "discoverable" mode, which a
     * laptop usually is not; a Bluetooth LE scan hears every device that advertises at all, so the list has
     * something in it even when the other side never opened its settings. Answers arrive on a binder
     * thread, so they are handed to the main one before they touch Compose's state.
     */
    private val leCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val found = runCatching { result.device.describe(result.rssi) }.getOrNull() ?: return
            main.post { devices = devices.withFound(found) }
        }
        // A failed LE scan is not worth a message of its own: classic discovery is still running.
        override fun onScanFailed(errorCode: Int) {}
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device = intent.device() ?: return
                    val rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt()
                    devices = devices.withFound(device.describe(rssi))
                }
                BluetoothAdapter.ACTION_DISCOVERY_STARTED -> { scanning = true; message = "" }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    scanning = false
                    runCatching { adapter?.bluetoothLeScanner?.stopScan(leCallback) }
                    message = if (devices.isEmpty()) "Nothing answered. Make sure the other device is discoverable, then scan again." else ""
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    enabled = adapter?.isEnabled == true
                    if (!enabled) { devices = emptyList(); scanning = false }
                    // Switched on while this screen is open: look around without a second tap.
                    else if (attached) scan()
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val device = intent.device() ?: return
                    devices = devices.map { if (it.address == device.address) it.copy(paired = device.isPaired()) else it }
                }
            }
        }
    }

    /** Re-reads what only the system knows: whether the radio is on and whether we may use it. */
    fun refresh() {
        enabled = runCatching { adapter?.isEnabled == true }.getOrDefault(false)
        permitted = required.all { app.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        if (adapter == null) message = "This phone has no Bluetooth radio."
        else if (!permitted) message = "Un1box needs the Bluetooth permission to scan."
        else if (!enabled) message = "Bluetooth is off. Turn it on to scan."
        else if (message == "This phone has no Bluetooth radio." || message.startsWith("Un1box needs") || message.startsWith("Bluetooth is off")) message = ""
    }

    fun attach() {
        if (attached) return
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        // EXPORTED, deliberately: ACTION_FOUND and the discovery and bond broadcasts are sent by the
        // Bluetooth stack, which is another app (not the framework). A receiver registered NOT_EXPORTED
        // never hears them on Android 14 and later, which is exactly how Scan did nothing at all.
        runCatching { androidx.core.content.ContextCompat.registerReceiver(app, receiver, filter, androidx.core.content.ContextCompat.RECEIVER_EXPORTED) }
        attached = true
        refresh()
    }

    fun detach() {
        if (!attached) return
        stop()
        runCatching { app.unregisterReceiver(receiver) }
        attached = false
    }

    /** Android 12 asks the user before an app may switch the radio on, so this opens that dialog. */
    fun askToTurnOn() {
        val on = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(on) }.onFailure { message = "Bluetooth could not be switched on." }
    }

    @SuppressLint("MissingPermission")  // guarded by `permitted` and by the radio's own state checks below
    fun scan() {
        val radio = adapter ?: run { message = "This phone has no Bluetooth radio."; return }
        if (!permitted) { message = "Un1box needs the Bluetooth permission to scan."; return }
        if (runCatching { radio.isEnabled }.getOrDefault(false).not()) { message = "Bluetooth is off. Turn it on to scan."; return }
        devices = emptyList()
        message = ""
        // A running discovery has to be cancelled first; Android refuses a second one otherwise.
        val started = runCatching { radio.cancelDiscovery(); radio.startDiscovery() }.getOrDefault(false)
        // Show the scan at once rather than waiting for DISCOVERY_STARTED: the row says Scanning… as soon
        // as the radio accepted it, and a refused start says so instead of doing nothing.
        scanning = started
        if (!started) message = "The scan could not start."
        runCatching { radio.bluetoothLeScanner?.startScan(leCallback) }
        main.removeCallbacks(scanTimeout)
        if (started) main.postDelayed(scanTimeout, 15_000)
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        runCatching { adapter?.cancelDiscovery() }
        runCatching { adapter?.bluetoothLeScanner?.stopScan(leCallback) }
        main.removeCallbacks(scanTimeout)
        scanning = false
    }

    /**
     * Pairs with a found device. The system shows its own dialog for a PIN or a confirmation, and the
     * bond-state broadcast brings the row up to date; nothing waits on it here.
     */
    fun pair(device: NearbyDevice) {
        val target = adapter?.getRemoteDevice(device.address)
        if (target == null) { message = "That device is no longer near."; return }
        val started = runCatching { if (target.bondState == BluetoothDevice.BOND_NONE) target.createBond() else true }.getOrDefault(false)
        if (!started) message = "Could not pair." else message = "Pairing…"
    }

    /** Hands [uri] to Android's share sheet, where Bluetooth is one of the destinations. */
    fun share(uri: Uri) {
        val mime = runCatching { app.contentResolver.getType(uri) }.getOrNull() ?: "*/*"
        val send = Intent(Intent.ACTION_SEND).setType(mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(Intent.createChooser(send, "Send with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { message = "Nothing could take the file." }
    }

    /** A BluetoothDevice from either API: the typed lookup from 33, the deprecated one before it. */
    private fun Intent.device(): BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33) {
        getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
    } else {
        @Suppress("DEPRECATION")
        getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
    }

    @SuppressLint("MissingPermission")
    private fun BluetoothDevice.isPaired() = runCatching { bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    private fun BluetoothDevice.describe(rssi: Int): NearbyDevice {
        val name = runCatching { name }.getOrNull()?.takeIf { it.isNotBlank() } ?: address
        val major = runCatching { bluetoothClass?.majorDeviceClass }.getOrNull()
        val kind = when (major) {
            BluetoothClassPhone -> "phone"
            BluetoothClassComputer -> "computer"
            BluetoothClassAudio -> "audio"
            BluetoothClassPeripheral -> "keyboard or mouse"
            else -> "device"
        }
        return NearbyDevice(address, name, kind, rssi, isPaired())
    }

    companion object {
        private const val BluetoothClassPhone = 0x200       // BluetoothClass.Device.Major.PHONE
        private const val BluetoothClassComputer = 0x100    // ... COMPUTER
        private const val BluetoothClassAudio = 0x400       // ... AUDIO_VIDEO
        private const val BluetoothClassPeripheral = 0x500  // ... PERIPHERAL

        /** What this Android version asks for before a scan: the modern pair, or location before Android 12. */
        val required: Array<String> =
            if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
}

/**
 * The list after one more answer from the radio. A device answers several times as the scan sweeps, so the
 * newest report replaces the older one for its address (its signal is the fresh one) and the closest device
 * comes first: that is the one a person is standing next to.
 */
internal fun List<NearbyDevice>.withFound(found: NearbyDevice): List<NearbyDevice> =
    (filterNot { it.address == found.address } + found).sortedByDescending { it.signal }

/** One device the radio answered with: what to show, and what pairing needs later. */
internal data class NearbyDevice(
    val address: String,
    val name: String,
    val kind: String,
    /** RSSI in dBm; closer is less negative. */
    val signal: Int,
    val paired: Boolean,
)
