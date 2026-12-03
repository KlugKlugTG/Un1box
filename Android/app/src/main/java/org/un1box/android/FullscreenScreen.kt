package org.un1box.android

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.material3.DatePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import kotlin.math.roundToInt
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalContext
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.FileOutputStream
import androidx.compose.ui.platform.testTag
import java.util.Calendar
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import androidx.compose.runtime.rememberCoroutineScope

/**
 * Full screen: the guest as large as the panel allows at its own aspect, with no device drawn.
 * On a tall phone the space under the guest holds the hardware buttons, where thumbs already are;
 * when there is no room for them they float over the guest and fade until the handle is tapped.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun FullscreenScreen(host: GuestHost, guestSurface: @Composable (Modifier) -> Unit) = DarkTheme {
    BackHandler { host.navigate(Screen.HOME) }
    var confirmStop by remember { mutableStateOf(false) }
    val skin = DeviceSkin.forBoard(host.selected?.board)
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).semantics { testTagsAsResourceId = true }) {
        // The guest is centred on the panel itself, with equal black borders above and below, so it
        // sits in the middle of the phone however it is held. The buttons dock in the lower border
        // when it can hold them; the guest shrinks a little to make room before they float instead.
        val bar = 88.dp
        val fit = with(LocalDensity.current) {
            fullscreenFit(skin, guestPixels(host.settings, host.selected?.board), maxWidth.toPx(), maxHeight.toPx(), bar.toPx(),
                host.settings.scaling, host.settings.integerScale, host.settings.realPxPerMm(host.selected?.board))
        }
        val docked = fit.docked
        val screenWidth = with(LocalDensity.current) { fit.width.toDp() }
        val screenHeight = with(LocalDensity.current) { fit.height.toDp() }
        if (docked) {
            GuestScreen(host, guestSurface, Modifier.requiredSize(screenWidth, screenHeight).align(Alignment.Center), overlayScale = 1f, inDeviceView = false)
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height((maxHeight - screenHeight) / 2), contentAlignment = Alignment.Center) {
                // The hardware keys sit on their own pane, so the black border does not look like a gap.
                Box(Modifier.padding(horizontal = 14.dp).clip(RoundedCornerShape(16.dp))
                    .ios6Lacquer(RoundedCornerShape(16.dp), Color(0xFF4E4E52), Color(0xFF141416), Color(0xFF050506), gloss = 0.5f)) {
                    ButtonBar(host, Modifier.fillMaxWidth().height(64.dp)) { confirmStop = true }
                }
            }
        } else {
            var visible by remember { mutableStateOf(true) }
            var touched by remember { mutableIntStateOf(0) }
            LaunchedEffect(visible, touched) { if (visible) { delay(4_000); visible = false } }
            GuestScreen(host, guestSurface, Modifier.requiredSize(screenWidth, screenHeight).align(Alignment.Center), overlayScale = 1f, inDeviceView = false)
            AnimatedVisibility(visible, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
                ButtonBar(host, Modifier.padding(16.dp).ios6Lacquer(RoundedCornerShape(16.dp), Color(0xFF3E3E42), Color(0xEE08080A),
                    Color(0xFF050506), gloss = 0.45f)
                    .height(88.dp).widthIn(max = 420.dp).fillMaxWidth(), onInteract = { touched++ }) { confirmStop = true }
            }
            if (!visible) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).size(72.dp, 28.dp).clip(RoundedCornerShape(14.dp))
                .clickable { visible = true }.testTag("show_controls").semantics { contentDescription = "Show controls" }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(40.dp, 5.dp).background(Color.White.copy(alpha = 0.45f), RoundedCornerShape(3.dp)))
            }
        }
        Text(host.status, Modifier.size(1.dp).testTag("session_status"), color = Color.Transparent)
        ErrorBanner(host.error, host::dismissError, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp))
    }
    if (confirmStop) StopDialog(host) { confirmStop = false }
}

@Composable
private fun ButtonBar(host: GuestHost, modifier: Modifier, onInteract: () -> Unit = {}, onStop: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var fakeCall by remember { mutableStateOf(false) }
    var fakeSms by remember { mutableStateOf(false) }
    var fakeBattery by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var pinClock by remember { mutableStateOf(false) }
    val hyperhleReleasesUrl = "https://github.com/KlugKlugTG/HyperHLE-Reborn/releases/latest"
    val hyperhlePackage = remember {
        val pm = context.packageManager
        runCatching {
            pm.getInstalledPackages(0).map { it.packageName }
                .firstOrNull { it == "org.hyperhle.reborn" || it.startsWith("org.hyperhle.reborn.") }
        }.getOrNull()
            ?: listOf("org.hyperhle.reborn", "org.hyperhle.reborn.unofficial").firstOrNull { pkg ->
                runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess
            }
    }
    val hyperhleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val pkg = hyperhlePackage
        if (pkg == null) {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(hyperhleReleasesUrl)))
            return@rememberLauncherForActivityResult
        }
        // Auto-place the IPA into HyperHLE's touchHLE_apps dir (shows in its picker), without running it.
        val placed = placeIpaInHyperHle(context, pkg, uri)
        if (placed) {
            android.widget.Toast.makeText(context, "Placed in HyperHLE apps", android.widget.Toast.LENGTH_SHORT).show()
        }
        try {
            val intent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(hyperhleReleasesUrl)))
        }
    }
    // The cellular drives need a modem: the iPhone boards have one, the iPods and the iPad not.
    val cellular = host.selected?.board in setOf("m68ap", "n82ap", "n88ap", "n90ap")
    val enabled = host.running
    Row(modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        // Volume on the left, like the device's left edge.
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            HardwareKey(LtIcons.VolumeDown, "Volume down", GuestButton.VOLUME_DOWN, host, enabled, onInteract, tag = "fs_volume_down")
            Spacer(Modifier.width(8.dp))
            HardwareKey(LtIcons.VolumeUp, "Volume up", GuestButton.VOLUME_UP, host, enabled, onInteract, tag = "fs_volume_up")
        }
        HomeKey(host, enabled, onInteract)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (host.settings.hitchButton) {
                SmallKey(LtIcons.Timeline, "Inspect frames", { onInteract(); host.openHitch() }, host.status in listOf("running", "paused"), tag = "hitch_button")
                Spacer(Modifier.width(8.dp))
            }
            if (host.carrierButton) {
                CarrierKey(host) { open -> SmallKey(LtIcons.Signal, "Carrier", { onInteract(); open() }, host.status in listOf("running", "paused"), tag = "fs_carrier") }
                Spacer(Modifier.width(8.dp))
            }
            HardwareKey(LtIcons.Power, "Sleep/Wake", GuestButton.POWER, host, enabled, onInteract, tag = "power_button")
            Spacer(Modifier.width(8.dp))
            Box {
                SmallKey(Icons.Filled.MoreVert, "More", { onInteract(); menu = true }, true, tag = "fullscreen_menu")
                if (fakeCall) FakeCallDialog(host) { fakeCall = false }
                if (FAKE_SMS_OFFERED && fakeSms) FakeSmsDialog(host) { fakeSms = false }
                if (FAKE_BATTERY_OFFERED && fakeBattery) FakeBatteryDialog(host) { fakeBattery = false }
                if (pinClock) PinClockDialog(host) { pinClock = false }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Exit full screen") }, leadingIcon = { Icon(LtIcons.FullscreenExit, null) },
                        onClick = { menu = false; host.navigate(Screen.HOME) }, modifier = Modifier.testTag("exit_fullscreen"))
                    DropdownMenuItem(text = { Text(if (host.paused) "Resume" else "Pause") }, leadingIcon = { Icon(if (host.paused) LtIcons.Play else LtIcons.Pause, null) },
                        onClick = { menu = false; host.setPaused(!host.paused) }, enabled = host.status in listOf("running", "paused"))
                    DropdownMenuItem(text = { Text("Screenshot") }, leadingIcon = { Icon(LtIcons.Camera, null) },
                        onClick = { menu = false; host.screenshot() }, enabled = host.status in listOf("running", "paused"))
                    if (cellular) {
                        DropdownMenuItem(text = { Text("Fake call") }, leadingIcon = { Icon(LtIcons.Phone, null) },
                            onClick = { menu = false; fakeCall = true }, enabled = host.status in listOf("running", "paused"), modifier = Modifier.testTag("fake_call"))
                        if (FAKE_SMS_OFFERED) {
                            DropdownMenuItem(text = { Text("Fake SMS") }, leadingIcon = { Icon(LtIcons.Message, null) },
                                onClick = { menu = false; fakeSms = true }, enabled = host.status in listOf("running", "paused"), modifier = Modifier.testTag("fake_sms"))
                        }
                    }
                    if (FAKE_BATTERY_OFFERED) {
                        DropdownMenuItem(text = { Text("Fake battery") }, leadingIcon = { Icon(LtIcons.Battery, null) },
                            onClick = { menu = false; fakeBattery = true }, enabled = host.status in listOf("running", "paused"), modifier = Modifier.testTag("fake_battery"))
                    }
                    DropdownMenuItem(text = { Text("Pin clock/date") }, leadingIcon = { Icon(LtIcons.History, null) },
                        onClick = { menu = false; pinClock = true }, enabled = host.selected != null, modifier = Modifier.testTag("pin_clock"))
                    if (host.settings.executionMode == ExecutionMode.HYPERHLE) {
                        DropdownMenuItem(text = { Text("Open in HyperHLE") }, leadingIcon = { Icon(LtIcons.Play, null) },
                            onClick = { menu = false; hyperhleLauncher.launch("*/*") }, modifier = Modifier.testTag("open_hyperhle"))
                    }
                    DropdownMenuItem(text = { Text("Inspect frames") }, leadingIcon = { Icon(LtIcons.Timeline, null) },
                        onClick = { menu = false; host.openHitch() }, enabled = host.status in listOf("running", "paused"))
                    DropdownMenuItem(text = { Text("Performance overlay: ${host.settings.overlay.label}") }, leadingIcon = { Icon(LtIcons.Speed, null) },
                        onClick = { host.settings.overlay = OverlayLevel.entries[(host.settings.overlay.ordinal + 1) % OverlayLevel.entries.size] })
                    DropdownMenuItem(text = { Text("Settings") }, leadingIcon = { Icon(Icons.Filled.Settings, null) },
                        onClick = { menu = false; host.navigate(Screen.SETTINGS) })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text(if (host.status == "stopping") "Force stop" else "Stop", color = LtColors.Danger) }, leadingIcon = { Icon(LtIcons.Stop, null, tint = LtColors.Danger) },
                        onClick = { menu = false; onStop() }, enabled = host.sessionOwned)
                }
            }
        }
    }
}

/** A guest hardware button: pressed while held, so press-and-hold gestures (power off) work. */
@Composable
private fun HardwareKey(icon: ImageVector, label: String, id: Int, host: GuestHost, enabled: Boolean, onInteract: () -> Unit, tag: String) {
    val haptic = LocalHapticFeedback.current
    Box(Modifier.size(48.dp).clip(CircleShape)
        .drawBehind {
            drawCircle(Brush.verticalGradient(listOf(Color(0xFF6E6E72), Color(0xFF2A2A2E), Color(0xFF101012))))
            drawCircle(Color.White.copy(alpha = 0.45f), radius = size.minDimension * 0.47f, style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
            drawCircle(Color.White.copy(alpha = 0.12f), radius = size.minDimension * 0.30f, style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
        }
        .semantics { contentDescription = label; role = Role.Button }.testTag(tag)
        .held(enabled, id, { button, down -> if (down) onInteract(); host.button(button, down) }) { if (host.settings.haptics) haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
        contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(22.dp), tint = Color.White.copy(alpha = if (enabled) 0.85f else 0.3f))
    }
}

@Composable
private fun SmallKey(icon: ImageVector, label: String, onClick: () -> Unit, enabled: Boolean, tag: String) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(enabled = enabled, onClick = onClick)
        .drawBehind {
            drawCircle(Color.White.copy(alpha = 0.06f))
            drawCircle(Color.White.copy(alpha = 0.18f), radius = size.minDimension * 0.47f, style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
        }
        .semantics { contentDescription = label }.testTag(tag), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(22.dp), tint = Color.White.copy(alpha = if (enabled) 0.75f else 0.3f))
    }
}

/** The Home button, drawn like the device's: a ring with a rounded square. */
@Composable
private fun HomeKey(host: GuestHost, enabled: Boolean, onInteract: () -> Unit, diameter: Dp = 64.dp) {
    val haptic = LocalHapticFeedback.current
    Box(Modifier.size(diameter).clip(CircleShape)
        .drawBehind {
            drawCircle(Brush.radialGradient(listOf(Color(0xFF2C2C30), Color(0xFF0A0A0C))))
            drawCircle(Color.White.copy(alpha = 0.30f), radius = size.minDimension * 0.475f, style = androidx.compose.ui.graphics.drawscope.Stroke(1.2f))
        }
        .semantics { contentDescription = "Home"; role = Role.Button }.testTag("home_button")
        .held(enabled, GuestButton.HOME, { button, down -> if (down) onInteract(); host.button(button, down) }) { if (host.settings.haptics) haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
        contentAlignment = Alignment.Center) {
        Box(Modifier.size(diameter * 0.3f).border(1.5.dp, Color.White.copy(alpha = if (enabled) 0.6f else 0.2f), RoundedCornerShape(diameter * 0.07f)))
    }
}

/**
 * A fake incoming call: the number rings the phone as if it had called, and Hang up is
 * the far end ending it -- the only way to take the ring screen down from here.
 */
@Composable
private fun FakeCallDialog(host: GuestHost, onDismiss: () -> Unit) {
    var number by remember { mutableStateOf("5551234") }
    AlertDialog(onDismissRequest = onDismiss, modifier = DialogTags, icon = { Icon(LtIcons.Phone, null) },
        title = { Text("Fake call", style = MaterialTheme.typography.titleMedium) },
        text = { Column {
            // The modem takes 1-20 digits, optionally after a '+': anything else is refused.
            OutlinedTextField(number, { typed -> number = typed.filter { it.isDigit() || it == '+' }.take(20) },
                singleLine = true, label = { Text("Number") }, modifier = Modifier.fillMaxWidth().testTag("fake_call_number"))
            Spacer(Modifier.height(8.dp))
            Text("The phone rings as if this number called. Hang up is the far end ending the call.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } },
        confirmButton = { Button(onClick = { host.fakeCall(number); onDismiss() },
            enabled = number.any { it.isDigit() }, modifier = Modifier.testTag("fake_call_ring")) { Text("Ring") } },
        neutralButton = { TextButton(onClick = { host.endFakeCall(); onDismiss() }, modifier = Modifier.testTag("fake_call_hangup")) { Text("Hang up") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

/** A fake SMS: it arrives as a real one would, on the lock screen and in Messages. */
@Composable
private fun FakeSmsDialog(host: GuestHost, onDismiss: () -> Unit) {
    var number by remember { mutableStateOf("5551234") }
    var message by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, modifier = DialogTags, icon = { Icon(LtIcons.Message, null) },
        title = { Text("Fake SMS", style = MaterialTheme.typography.titleMedium) },
        text = { Column {
            OutlinedTextField(number, { typed -> number = typed.filter { it.isDigit() || it == '+' }.take(20) },
                singleLine = true, label = { Text("Number") }, modifier = Modifier.fillMaxWidth().testTag("fake_sms_number"))
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(message, { if (it.length <= 160) message = it }, label = { Text("Message") }, minLines = 2,
                modifier = Modifier.fillMaxWidth().testTag("fake_sms_text"))
        } },
        confirmButton = { Button(onClick = { host.fakeSms(number, message); onDismiss() },
            enabled = number.any { it.isDigit() } && message.isNotEmpty(), modifier = Modifier.testTag("fake_sms_send")) { Text("Send") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

/** A fake battery: what the gas gauge/PMU reports, and what the charging path says. */
@Composable
private fun FakeBatteryDialog(host: GuestHost, onDismiss: () -> Unit) {
    // What the last Apply set, so reopening the dialog shows the fake battery in force
    // rather than the model's own default.
    var level by remember { mutableIntStateOf(host.settings.fakeBatteryLevel) }
    var charging by remember { mutableIntStateOf(host.settings.fakeBatteryCharging) }
    val modes = listOf("Auto", "On", "Off")
    AlertDialog(onDismissRequest = onDismiss, modifier = DialogTags, icon = { Icon(LtIcons.Battery, null) },
        title = { Text("Fake battery", style = MaterialTheme.typography.titleMedium) },
        text = { Column {
            Text("$level%", style = MaterialTheme.typography.titleLarge)
            Slider(level.toFloat(), { level = it.roundToInt() }, valueRange = 0f..100f, modifier = Modifier.testTag("fake_battery_level"))
            Ios6Segmented(modes, charging, { charging = it })
            Spacer(Modifier.height(8.dp))
            Text("The guest shows the new level at its next battery poll, a few seconds from now.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } },
        confirmButton = { Button(onClick = {
            host.settings.fakeBatteryLevel = level; host.settings.fakeBatteryCharging = charging
            host.setBattery(level, charging); onDismiss()
        }, modifier = Modifier.testTag("fake_battery_apply")) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}


@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun PinClockDialog(host: GuestHost, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val now = System.currentTimeMillis()
    val cal = Calendar.getInstance()
    val dpState = rememberDatePickerState(initialSelectedDateMillis = now)
    val tpState = rememberTimePickerState(initialHour = cal.get(Calendar.HOUR_OF_DAY), initialMinute = cal.get(Calendar.MINUTE))
    var result by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, modifier = DialogTags, icon = { Icon(LtIcons.History, null) },
        title = { Text("Pin clock/date", style = MaterialTheme.typography.titleMedium) },
        text = { Column {
            DatePicker(state = dpState)
            Spacer(Modifier.height(8.dp))
            TimePicker(state = tpState)
            result?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        } },
        confirmButton = {
            Row {
                TextButton(onClick = {
                    scope.launch {
                        result = withContext(Dispatchers.IO) { pinGuestClock(context, host.selected?.id ?: "", 0L) }
                    }
                }) { Text("Host clock") }
                Button(onClick = {
                    val dateMillis = dpState.selectedDateMillis ?: now
                    val zone = ZoneId.systemDefault()
                    val localDate = Instant.ofEpochMilli(dateMillis).atZone(ZoneOffset.UTC).toLocalDate()
                    val localDateTime = localDate.atTime(tpState.hour, tpState.minute)
                    val epoch = localDateTime.atZone(zone).toEpochSecond()
                    scope.launch {
                        result = withContext(Dispatchers.IO) { pinGuestClock(context, host.selected?.id ?: "", epoch) }
                    }
                }, modifier = Modifier.testTag("pin_clock_apply")) { Text("Pin") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } })
}

/** Copies [ipaUri] into HyperHLE-Reborn's touchHLE_apps directory via its exported DocumentsProvider,
 *  so it shows up in HyperHLE's app picker. Returns true on success. Does not launch/run the app. */
fun placeIpaInHyperHle(context: android.content.Context, pkg: String, ipaUri: Uri): Boolean {
    return try {
        val authority = "$pkg.provider"
        val rootDocId = "root"
        val rootUri = DocumentsContract.buildDocumentUri(authority, rootDocId)

        // Find or create touchHLE_apps under the root.
        var appsUri: Uri? = null
        context.contentResolver.query(
            DocumentsContract.buildChildDocumentsUri(authority, rootDocId),
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE),
            null, null, null
        )?.use { c ->
            val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            while (c.moveToNext()) {
                if (nameIdx >= 0 && mimeIdx >= 0 && idIdx >= 0 &&
                    c.getString(nameIdx) == "touchHLE_apps" &&
                    c.getString(mimeIdx) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    val id = c.getString(idIdx)
                    appsUri = DocumentsContract.buildDocumentUri(authority, id)
                }
            }
        }
        if (appsUri == null) {
            appsUri = DocumentsContract.createDocument(
                context.contentResolver, rootUri,
                DocumentsContract.Document.MIME_TYPE_DIR, "touchHLE_apps"
            )
        }
        if (appsUri == null) return false

        // Derive a file name from the picked uri.
        var fileName = "imported.ipa"
        context.contentResolver.query(ipaUri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) c.getString(idx)?.let { if (it.isNotBlank()) fileName = it }
            }
        }

        val newDocUri = DocumentsContract.createDocument(
            context.contentResolver, appsUri, "application/octet-stream", fileName
        ) ?: return false

        context.contentResolver.openFileDescriptor(newDocUri, "w")?.use { pfd ->
            FileOutputStream(pfd.fileDescriptor).use { out ->
                context.contentResolver.openInputStream(ipaUri)?.use { inp -> inp.copyTo(out) }
                    ?: return false
            }
        } ?: return false
        true
    } catch (e: Exception) {
        false
    }
}

/** Lists the file names in HyperHLE-Reborn's touchHLE_apps directory via its exported DocumentsProvider. */
fun listHyperHleApps(context: android.content.Context, pkg: String): List<String> {
    return try {
        val authority = "$pkg.provider"
        val rootDocId = "root"
        var appsDocId: String? = null
        context.contentResolver.query(
            DocumentsContract.buildChildDocumentsUri(authority, rootDocId),
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE),
            null, null, null
        )?.use { c ->
            val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            while (c.moveToNext()) {
                if (nameIdx >= 0 && mimeIdx >= 0 && idIdx >= 0 &&
                    c.getString(nameIdx) == "touchHLE_apps" &&
                    c.getString(mimeIdx) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    appsDocId = c.getString(idIdx)
                }
            }
        } ?: return emptyList()
        val dirId = appsDocId ?: return emptyList()
        val names = mutableListOf<String>()
        context.contentResolver.query(
            DocumentsContract.buildChildDocumentsUri(authority, dirId),
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) c.getString(0)?.let { names.add(it) }
        }
        names.sorted()
    } catch (e: Exception) {
        emptyList()
    }
}

/** Deletes [name] from HyperHLE-Reborn's touchHLE_apps directory via its exported DocumentsProvider. */
fun removeHyperHleApp(context: android.content.Context, pkg: String, name: String): Boolean {
    return try {
        val authority = "$pkg.provider"
        var appsDocId: String? = null
        context.contentResolver.query(
            DocumentsContract.buildChildDocumentsUri(authority, "root"),
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE),
            null, null, null
        )?.use { c ->
            val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            while (c.moveToNext()) {
                if (nameIdx >= 0 && mimeIdx >= 0 && idIdx >= 0 &&
                    c.getString(nameIdx) == "touchHLE_apps" &&
                    c.getString(mimeIdx) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    appsDocId = c.getString(idIdx)
                }
            }
        }
        val dirId = appsDocId ?: return false
        var targetId: String? = null
        context.contentResolver.query(
            DocumentsContract.buildChildDocumentsUri(authority, dirId),
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { c ->
            val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            while (c.moveToNext()) {
                if (nameIdx >= 0 && idIdx >= 0 && c.getString(nameIdx) == name) {
                    targetId = c.getString(idIdx)
                }
            }
        }
        val id = targetId ?: return false
        DocumentsContract.deleteDocument(
            context.contentResolver,
            DocumentsContract.buildDocumentUri(authority, id)
        )
    } catch (e: Exception) {
        false
    }
}
