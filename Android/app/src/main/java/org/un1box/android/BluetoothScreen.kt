package org.un1box.android

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp

/**
 * Settings › Bluetooth: what the phone's radio can see, and the one thing worth doing with it — putting a
 * file on a computer or another phone that is simply nearby. Pairing is the system's own dialog; sending is
 * Android's share sheet, where Bluetooth is a destination like any other.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun BluetoothScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val radio = remember { BluetoothRadio(context) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        radio.refresh()
        if (grants.isNotEmpty() && grants.values.all { it }) radio.scan()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) radio.share(uri)
    }
    // The receiver lives as long as the screen: leaving Settings stops the scan instead of draining the radio.
    DisposableEffect(Unit) {
        radio.attach()
        onDispose { radio.detach() }
    }
    Ios6Page(Modifier.semantics { testTagsAsResourceId = true }) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Ios6NavBar("Bluetooth", start = { Ios6BackButton("Back", onBack, tag = "bluetooth_back") })
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).testTag("bluetooth_settings")) {
                // The page a person actually opens first is iOS's own Bluetooth settings, inside the emulated
                // device, and that one searches forever: say which Bluetooth this is before anything else.
                Text("This is your phone's Bluetooth, not the emulated device's. The iPod or iPhone inside Un1box has a Bluetooth chip of its own, and nothing outside it can be paired: iOS's Bluetooth settings keep searching and find nothing.",
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                SettingsGroup("Bluetooth") {
                    SwitchRow(LtIcons.Bluetooth, "Bluetooth", "Find a phone, tablet or computer near you", radio.enabled, "bluetooth_toggle") { on ->
                        if (!on) radio.stop()
                        else if (!radio.permitted) permissions.launch(BluetoothRadio.required)
                        // Already on: there is no state change to wait for, so scan here or the switch
                        // would look dead (the system dialog only appears when the radio is off).
                        else if (radio.enabled) radio.scan()
                        else radio.askToTurnOn()
                    }
                    ActionRow(LtIcons.Bluetooth, "Scan", if (radio.scanning) "Scanning…" else "Look for devices nearby", tag = "bluetooth_scan") {
                        // One tap does the whole thing: the permission, the radio and the sweep, in that order.
                        if (!radio.permitted) permissions.launch(BluetoothRadio.required)
                        else if (!radio.enabled) radio.askToTurnOn()
                        else radio.scan()
                    }
                }
                val status = when {
                    radio.message.isNotEmpty() -> radio.message
                    radio.scanning -> "Scanning…"
                    radio.enabled && radio.devices.isEmpty() -> "Tap Scan to look for devices nearby."
                    else -> ""
                }
                if (status.isNotEmpty()) Text(status, Modifier.padding(horizontal = 16.dp, vertical = 6.dp).testTag("bluetooth_message"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SectionLabel("Nearby devices")
                GlassSurface(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        if (radio.devices.isEmpty()) Text("No devices yet.", Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        for (device in radio.devices) NearbyRow(device) { radio.pair(device) }
                    }
                }
                SettingsGroup("Send") {
                    ActionRow(LtIcons.Upload, "Send a file", "Choose a file, then pick Bluetooth in the share sheet", tag = "bluetooth_send") {
                        picker.launch(arrayOf("*/*"))
                    }
                }
                Text("The file travels through Android's own Bluetooth share; Un1box only finds the devices and pairs with them.",
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(28.dp))
            }
        }
    }
}

/** One found device: what it is, how strong its signal is, and whether pairing still has to happen. */
@Composable
private fun NearbyRow(device: NearbyDevice, onPair: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = !device.paired, onClick = onPair)
        .padding(horizontal = 16.dp, vertical = 10.dp).testTag("bluetooth_device_${device.address}"),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(device.name, style = MaterialTheme.typography.bodyLarge)
            Text("${device.kind} · ${device.address} · ${device.signal} dBm", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(if (device.paired) "Paired" else "Pair", style = MaterialTheme.typography.labelLarge,
            color = if (device.paired) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
    }
}
