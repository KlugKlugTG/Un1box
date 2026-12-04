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
import androidx.activity.result.contract.ActivityResultContract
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
    val skin = deviceSkin(host.settings, host.selected?.board)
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
    var pinClock by remember { mutableStateOf(false) }
    val hyperHle = rememberHyperHleBridge()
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
                            onClick = { menu = false; hyperHle.start() }, modifier = Modifier.testTag("open_hyperhle"))
                        DropdownMenuItem(text = { Text("Open HyperHLE Reborn") }, leadingIcon = { Icon(LtIcons.Play, null) },
                            onClick = { menu = false; hyperHle.open() }, modifier = Modifier.testTag("launch_hyperhle"))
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

private const val HYPERHLE_PREFS = "hyperhle"
private const val HYPERHLE_TREE_KEY = "treeUri"
internal const val HYPERHLE_RELEASES_URL = "https://github.com/KlugKlugTG/HyperHLE-Reborn/releases/latest"

/**
 * The folder HyperHLE-Reborn's app picker lists apps from. This fork renamed it from
 * touchHLE_apps and copies the old one forward on its first run, so both names are looked for.
 */
private const val HYPERHLE_APPS_DIR = "HyperHLE_apps"
private const val HYPERHLE_LEGACY_APPS_DIR = "touchHLE_apps"

/** Package names HyperHLE has shipped under; a fork keeps its own applicationId, so all are tried. */
private val HYPERHLE_PACKAGES = listOf(
    "org.hyperhle.reborn", "org.hyperhle.reborn.unofficial", "org.touchhle.android"
)

/** HyperHLE's launcher activity: the fork reuses touchHLE's, whatever its package is called. */
private const val HYPERHLE_MAIN_ACTIVITY = "org.touchhle.android.MainActivity"

/**
 * Finds the installed HyperHLE-Reborn package, whatever branding or applicationId the fork uses:
 * through its documents provider first (its authority names it), then the package names it is
 * known by, then any launcher app that calls itself HyperHLE.
 */
fun findHyperHlePackage(context: android.content.Context): String? {
    val pm = context.packageManager
    val providers = runCatching {
        pm.queryIntentContentProviders(Intent("android.content.action.DOCUMENTS_PROVIDER"), 0)
            .mapNotNull { it.providerInfo }
    }.getOrDefault(emptyList())
    // HyperHLE-Reborn itself first; plain touchHLE also exposes touchHLE_apps, so it only counts
    // when nothing named HyperHLE is installed.
    val byProvider = (providers.firstOrNull { info ->
        info.authority.orEmpty().lowercase().contains("hyperhle") || info.packageName.lowercase().contains("hyperhle")
    } ?: providers.firstOrNull { info ->
        info.authority.orEmpty().lowercase().contains("touchhle") || info.packageName.lowercase().contains("touchhle")
    })?.packageName
    if (byProvider != null) return byProvider
    for (pkg in HYPERHLE_PACKAGES.take(2)) {
        if (runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess) return pkg
    }
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return runCatching {
        pm.queryIntentActivities(launcher, 0).firstOrNull { info ->
            val pkg = info.activityInfo.packageName.lowercase()
            pkg.contains("hyperhle") || pkg.contains("touchhle") ||
                info.loadLabel(pm).toString().lowercase().contains("hyperhle")
        }?.activityInfo?.packageName
    }.getOrNull()
}

/**
 * Starts HyperHLE's own window. startActivity() is not limited by package visibility, so this tries
 * the real launch intents instead of trusting a package query, and only reports failure when every
 * one of them threw: its launcher intent, its known activity, then MAIN/LAUNCHER for the package.
 * Callers must never send the user to a browser from here; a browser is only for the download page.
 */
internal fun launchHyperHle(context: android.content.Context): Boolean {
    val pm = context.packageManager
    val candidates = buildList {
        findHyperHlePackage(context)?.let { add(it) }
        runCatching {
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.packageName }
                .filter { p -> p.lowercase().let { it.contains("hyperhle") || it.contains("touchhle") } }
        }.getOrDefault(emptyList()).forEach { add(it) }
        HYPERHLE_PACKAGES.forEach { add(it) }
    }.distinct()

    for (pkg in candidates) {
        val intents = listOfNotNull(
            runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull()
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            Intent(Intent.ACTION_MAIN).setClassName(pkg, HYPERHLE_MAIN_ACTIVITY).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
        for (intent in intents) {
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
    }
    return false
}

/** The persisted SAF tree the user granted for HyperHLE's files directory, if any. */
fun hyperHleTreeUri(context: android.content.Context): Uri? {
    val raw = context.getSharedPreferences(HYPERHLE_PREFS, android.content.Context.MODE_PRIVATE)
        .getString(HYPERHLE_TREE_KEY, null) ?: return null
    return runCatching { Uri.parse(raw) }.getOrNull()
}

/**
 * The document the folder picker opens at: HyperHLE's own files folder, addressed through its
 * documents provider. Android 11+ will not let the picker anywhere near Android/data by path (and
 * MANAGE_EXTERNAL_STORAGE does not help either), but HyperHLE publishes that same directory as a
 * documents-provider root, and a folder picked there is granted to us normally. The apps folder
 * inside it is the actual target; this root always exists, even before HyperHLE's first run.
 */
private fun hyperHleAppsDocumentUri(context: android.content.Context): Uri? {
    val pkg = findHyperHlePackage(context) ?: return null
    return runCatching { DocumentsContract.buildDocumentUri("$pkg.provider", "root") }.getOrNull()
}

/** ACTION_OPEN_DOCUMENT_TREE, opened inside HyperHLE's apps folder so the user just confirms it. */
internal class HyperHleFolderContract : ActivityResultContract<Unit?, Uri?>() {
    override fun createIntent(context: android.content.Context, input: Unit?): Intent {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        )
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            hyperHleAppsDocumentUri(context)?.let { intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
        }
        return intent
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == android.app.Activity.RESULT_OK) intent?.data else null
}

/** Whether [uri] is a tree inside HyperHLE's own directory rather than some other folder. */
private fun isHyperHleTree(context: android.content.Context, uri: Uri): Boolean {
    val pkg = findHyperHlePackage(context) ?: return false
    if (uri.authority == "$pkg.provider") return true
    // A folder picked through internal storage still counts, as long as it is HyperHLE's own dir
    // (older devices let the picker there; Android 11+ refuses before we ever see it).
    val treeId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return false
    return uri.authority == "com.android.externalstorage.documents" && treeId.contains(pkg)
}

/**
 * Persists a folder grant for HyperHLE's apps folder, after checking it really is that folder and
 * that the grant actually works both ways.
 */
fun rememberHyperHleTree(context: android.content.Context, uri: Uri): Boolean {
    if (!isHyperHleTree(context, uri)) return false
    val kept = try {
        context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        true
    } catch (e: Exception) {
        false
    }
    if (!kept) return false
    val usable = hyperHleAppsDir(context, uri)?.let { it.canRead() && it.canWrite() } == true
    if (!usable) {
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        return false
    }
    context.getSharedPreferences(HYPERHLE_PREFS, android.content.Context.MODE_PRIVATE)
        .edit().putString(HYPERHLE_TREE_KEY, uri.toString()).apply()
    return true
}

private fun hyperHleAppsDir(context: android.content.Context, tree: Uri? = hyperHleTreeUri(context)): androidx.documentfile.provider.DocumentFile? {
    if (tree == null) return null
    val root = runCatching { androidx.documentfile.provider.DocumentFile.fromTreeUri(context, tree) }.getOrNull()
        ?: return null
    // The picker may have handed over the apps folder itself, or HyperHLE's files folder holding it.
    if (root.name == HYPERHLE_APPS_DIR || root.name == HYPERHLE_LEGACY_APPS_DIR) return root
    val existing = listOf(HYPERHLE_APPS_DIR, HYPERHLE_LEGACY_APPS_DIR)
        .firstNotNullOfOrNull { name -> root.findFile(name)?.takeIf { it.isDirectory } }
    if (existing != null) return existing
    return runCatching { root.createDirectory(HYPERHLE_APPS_DIR) }.getOrNull()
}

/** Copies [ipaUri] into HyperHLE-Reborn's apps directory (via the granted folder), so it
 *  shows up in HyperHLE's app picker. Returns true on success. Does not launch/run the app. */
fun placeIpaInHyperHle(context: android.content.Context, ipaUri: Uri): Boolean {
    return try {
        val dir = hyperHleAppsDir(context) ?: return false
        var fileName = "imported.ipa"
        context.contentResolver.query(ipaUri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) c.getString(idx)?.let { if (it.isNotBlank()) fileName = it }
            }
        }
        val target = dir.findFile(fileName) ?: dir.createFile("application/octet-stream", fileName)
            ?: return false
        context.contentResolver.openOutputStream(target.uri, "w")?.use { out ->
            context.contentResolver.openInputStream(ipaUri)?.use { inp -> inp.copyTo(out) } ?: return false
        } ?: return false
        true
    } catch (e: Exception) {
        false
    }
}

/**
 * One IPA in HyperHLE-Reborn's apps folder, as the app drawer shows it: the file it is stored as,
 * the name its own bundle gives it, and its icon when the IPA ships one.
 */
internal data class HyperHleApp(
    val fileName: String,
    val label: String,
    val icon: android.graphics.Bitmap?,
)

/** Where the drawer keeps each app's decoded icon and name, keyed by the IPA it came from. */
private const val HYPERHLE_ICON_CACHE = "hyperhle_icons"

private fun hyperHleCacheKey(name: String): String = runCatching {
    java.security.MessageDigest.getInstance("MD5").digest(name.toByteArray())
        .joinToString("") { "%02x".format(it) }
}.getOrDefault(name.hashCode().toString())

/**
 * The icon and display name for one IPA. An IPA is a zip whose app bundle is the first folder
 * under Payload/, so its name and a PNG called something like Icon@2x.png are read straight from
 * it. Both are cached against the file's size and date: the ZIP is walked once, not on every open.
 */
internal fun hyperHleApp(context: android.content.Context, fileName: String): HyperHleApp {
    val cache = java.io.File(context.cacheDir, HYPERHLE_ICON_CACHE).apply { mkdirs() }
    val key = hyperHleCacheKey(fileName)
    val file = hyperHleAppsDir(context)?.findFile(fileName)
    val stamp = file?.let { "${it.length()}:${it.lastModified()}" }
    val meta = java.io.File(cache, "$key.meta")
    val labelFile = java.io.File(cache, "$key.name")
    val iconFile = java.io.File(cache, "$key.png")
    if (stamp != null && meta.isFile && runCatching { meta.readText() }.getOrNull() == stamp) {
        val cached = runCatching { labelFile.readText() }.getOrNull()?.takeIf { it.isNotBlank() }
        if (cached != null) {
            val icon = if (iconFile.isFile) {
                android.graphics.BitmapFactory.decodeFile(iconFile.path)
            } else null
            return HyperHleApp(fileName, cached, icon)
        }
    }
    val (bundle, png) = if (file != null) readHyperHleIpa(context, file) else (null to null)
    val label = bundle?.takeIf { it.isNotBlank() } ?: fileName.substringBeforeLast('.')
    val icon = png?.let { decodeHyperHleIcon(it) }
    if (stamp != null) runCatching {
        labelFile.writeText(label)
        meta.writeText(stamp)
        if (icon != null) {
            java.io.FileOutputStream(iconFile).use { icon.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        } else {
            iconFile.delete()
        }
    }
    return HyperHleApp(fileName, label, icon)
}

/** Walks the IPA once: the name of its Payload/<Name>.app bundle, and its largest icon PNG. */
private fun readHyperHleIpa(
    context: android.content.Context,
    file: androidx.documentfile.provider.DocumentFile,
): Pair<String?, ByteArray?> {
    var bundle: String? = null
    var best: ByteArray? = null
    var bestSize = 0L
    runCatching {
        context.contentResolver.openInputStream(file.uri)?.use { raw ->
            java.util.zip.ZipInputStream(java.io.BufferedInputStream(raw)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val path = entry.name ?: continue
                    if (!path.startsWith("Payload/")) continue
                    if (bundle == null) {
                        val app = path.removePrefix("Payload/").substringBefore('/')
                        if (app.endsWith(".app", ignoreCase = true)) bundle = app.dropLast(4)
                    }
                    // Icons sit in the bundle as Icon.png, Icon@2x.png, AppIcon60x60@2x.png and so on;
                    // the largest one is the sharpest the tile can get without decoding every size.
                    val name = path.substringAfterLast('/').lowercase()
                    if (!name.endsWith(".png") || "icon" !in name) continue
                    val size = entry.size
                    if (size <= 0L || size > 3_000_000L || size <= bestSize) continue
                    best = zip.readBytes()
                    bestSize = size
                }
            }
        }
    }
    return bundle to best
}

/** Decodes an icon at roughly [max] pixels a side, which is all a tile needs. */
private fun decodeHyperHleIcon(bytes: ByteArray, max: Int = 192): android.graphics.Bitmap? = runCatching {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= max && bounds.outHeight / (sample * 2) >= max) sample *= 2
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
        android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
}.getOrNull()

/** Lists the file names in HyperHLE-Reborn's apps directory (via the granted folder). */
fun listHyperHleApps(context: android.content.Context): List<String> {
    return try {
        hyperHleAppsDir(context)?.listFiles()?.mapNotNull { it.name }?.sorted() ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }
}

/** Deletes [name] from HyperHLE-Reborn's apps directory (via the granted folder). */
fun removeHyperHleApp(context: android.content.Context, name: String): Boolean {
    return try {
        hyperHleAppsDir(context)?.findFile(name)?.delete() ?: false
    } catch (e: Exception) {
        false
    }
}

private fun hyperHleToast(context: android.content.Context, text: String, long: Boolean = false) {
    android.widget.Toast.makeText(
        context, text, if (long) android.widget.Toast.LENGTH_LONG else android.widget.Toast.LENGTH_SHORT
    ).show()
}

/**
 * The HyperHLE side of the mode, shared by the full-screen menu and the Devices sheet: pick an IPA,
 * copy it into HyperHLE's apps folder without running it, and open HyperHLE so it shows up in its
 * picker. HyperHLE takes no file through an intent (its view filter is commented out), so the copy
 * has to be ours, and it goes through the one grant Android 11+ still allows: HyperHLE's own
 * documents-provider folder, picked once through the folder picker.
 */
internal class HyperHleBridge(private val context: android.content.Context) {
    /** Bumped when the folder grant or its contents change, so a listing can key off it. */
    var revision by mutableStateOf(0)
        private set

    /** Set by [rememberHyperHleBridge] to the pickers this composition owns. */
    var pickIpa: () -> Unit = {}
    var pickFolder: () -> Unit = {}
    private var pendingIpa: Uri? = null

    fun hasFolder(): Boolean = hyperHleTreeUri(context) != null

    /** The drawer's apps, with their own icons and names; read the ZIPs on a worker thread. */
    fun apps(): List<HyperHleApp> = listHyperHleApps(context).map { hyperHleApp(context, it) }
    fun refresh() { revision++ }
    fun openFolderPicker() = pickFolder()

    fun remove(name: String) {
        if (removeHyperHleApp(context, name)) {
            hyperHleToast(context, "Removed $name")
            revision++
        }
    }

    /** "Open IPA in HyperHLE": download page when it isn't installed, otherwise choose an IPA. */
    fun start() {
        if (findHyperHlePackage(context) == null) {
            openDownloadPage()
            return
        }
        pickIpa()
    }

    fun acceptIpa(uri: Uri) {
        if (findHyperHlePackage(context) == null) {
            openDownloadPage()
            return
        }
        if (placeIpaInHyperHle(context, uri)) {
            hyperHleToast(context, "Placed in HyperHLE apps")
            revision++
            // A placed app is openable straight away, so HyperHLE comes up on it.
            open()
            return
        }
        // No usable folder yet: keep the IPA, ask for the folder once, then place it.
        pendingIpa = uri
        hyperHleToast(context, "Choose HyperHLE's folder to add the IPA", long = true)
        pickFolder()
    }

    fun acceptFolder(tree: Uri) {
        if (!rememberHyperHleTree(context, tree)) {
            hyperHleToast(context, "Pick the folder under HyperHLE in the picker's sidebar", long = true)
            return
        }
        revision++
        val ipa = pendingIpa ?: run { hyperHleToast(context, "HyperHLE folder granted"); return }
        pendingIpa = null
        if (placeIpaInHyperHle(context, ipa)) {
            hyperHleToast(context, "Placed in HyperHLE apps")
            revision++
        } else {
            hyperHleToast(context, "Couldn't copy the IPA into HyperHLE's folder", long = true)
        }
        if (!launchHyperHle(context)) {
            hyperHleToast(context, "Couldn't open HyperHLE-Reborn", long = true)
        }
    }

    /**
     * Opens HyperHLE itself, which is where its apps run: a tile in the drawer and the "Open
     * HyperHLE Reborn" row both land here, and so does a placed IPA. HyperHLE takes no app through
     * an intent, so this is as close to opening one app directly as the integration can get.
     * A browser is only ever for the download page.
     */
    fun open() {
        if (launchHyperHle(context)) return
        // Only an absent app is a download problem; an installed one that would not open is not,
        // and sending that user to a browser is exactly what made this look broken.
        if (findHyperHlePackage(context) == null) {
            hyperHleToast(context, "HyperHLE-Reborn isn't installed. Opening its download page.", long = true)
            openDownloadPage()
        } else {
            hyperHleToast(
                context,
                "HyperHLE-Reborn is installed but its window would not open. Open it from your home screen.",
                long = true
            )
        }
    }

    private fun openDownloadPage() {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(HYPERHLE_RELEASES_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

/** The bridge with its two pickers attached; the IPA and folder pickers survive recomposition. */
@Composable
internal fun rememberHyperHleBridge(): HyperHleBridge {
    val context = LocalContext.current
    val bridge = remember { HyperHleBridge(context) }
    val ipaPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) bridge.acceptIpa(uri)
    }
    val folderPicker = rememberLauncherForActivityResult(HyperHleFolderContract()) { tree ->
        if (tree != null) bridge.acceptFolder(tree)
    }
    bridge.pickIpa = { ipaPicker.launch("*/*") }
    bridge.pickFolder = { folderPicker.launch(Unit) }
    return bridge
}
