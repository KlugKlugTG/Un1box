package org.un1box.android

import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import kotlin.math.roundToInt
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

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
    val skin = DeviceSkin.forBoard(host.selected?.board).withCase(host.settings.caseColour).withHome(host.settings.homeColour)
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).semantics { testTagsAsResourceId = true }) {
        // The guest is centred on the panel itself, with equal black borders above and below, so it
        // sits in the middle of the phone however it is held. The buttons dock in the lower border
        // when it can hold them; the guest shrinks a little to make room before they float instead.
        val bar = 88.dp
        val fit = with(LocalDensity.current) {
            fullscreenFit(skin, screenPixels(host.selected?.board), maxWidth.toPx(), maxHeight.toPx(), bar.toPx(),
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
            var toolsOpen by remember { mutableStateOf(false) }
            LaunchedEffect(visible, touched, toolsOpen) {
                if (visible && !toolsOpen) { delay(4_000); visible = false }
            }
            GuestScreen(host, guestSurface, Modifier.requiredSize(screenWidth, screenHeight).align(Alignment.Center), overlayScale = 1f, inDeviceView = false)
            AnimatedVisibility(visible, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
                ButtonBar(host, Modifier.padding(16.dp).ios6Lacquer(RoundedCornerShape(16.dp), Color(0xFF3E3E42), Color(0xEE08080A),
                    Color(0xFF050506), gloss = 0.45f)
                    .height(88.dp).widthIn(max = 420.dp).fillMaxWidth(), onInteract = { touched++ }, onTools = { toolsOpen = it }) { confirmStop = true }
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
private fun ButtonBar(host: GuestHost, modifier: Modifier, onInteract: () -> Unit = {},
                      onTools: (Boolean) -> Unit = {}, onStop: () -> Unit) {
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
            GuestTools(host, true, onStop, onInteract = onInteract, onTools = onTools)
        }
    }
}

@Composable
internal fun GuestTools(host: GuestHost, fullscreen: Boolean, onStop: () -> Unit,
                        modifier: Modifier = Modifier, onInteract: () -> Unit = {}, onTools: (Boolean) -> Unit = {}) {
    var charger by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var fakeCall by remember { mutableStateOf(false) }
    var fakeSms by remember { mutableStateOf(false) }
    var fakeBattery by remember { mutableStateOf(false) }
    var enterText by remember { mutableStateOf(false) }
    // A fullscreen toolbar fading out would dispose its popup or dialog with it.
    if (fullscreen && (menu || charger || fakeCall || fakeSms || fakeBattery || enterText)) {
        DisposableEffect(Unit) {
            onTools(true)
            onDispose { onTools(false) }
        }
    }
    // The cellular drives need a modem: the iPhone boards have one, the iPods and the iPad not.
    val cellular = host.selected?.board in setOf("m68ap", "n82ap", "n88ap", "n90ap")
    val density = LocalDensity.current
    val insets = WindowInsets.safeDrawing
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    var top by remember { mutableIntStateOf(0) }
    Box(modifier.onGloballyPositioned { top = it.positionInWindow().y.roundToInt() },
        contentAlignment = Alignment.Center) {
        if (fullscreen) {
            SmallKey(Icons.Filled.MoreVert, "More", { onInteract(); menu = true }, true, tag = "fullscreen_menu")
        } else {
            DockButton(Icons.Filled.MoreVert, "Tools", { menu = true }, Modifier.fillMaxWidth(), tag = "device_tools")
        }
        if (charger) ChargingDialog(host) { charger = false }
        if (fakeCall) FakeCallDialog(host) { fakeCall = false }
        if (FAKE_SMS_OFFERED && fakeSms) FakeSmsDialog(host) { fakeSms = false }
        if (FAKE_BATTERY_OFFERED && fakeBattery) FakeBatteryDialog(host) { fakeBattery = false }
        if (enterText) TypeTextDialog(host) { enterText = false }
        val space = with(density) { (top - insets.getTop(this)).toDp() - 20.dp }
        DropdownMenu(menu, { menu = false }, aboveAnchor = true,
            modifier = Modifier.widthIn(max = (screenWidth - 20.dp).coerceAtLeast(1.dp))
                .heightIn(max = space.coerceAtLeast(48.dp))) {
            if (fullscreen) DropdownMenuItem(text = { Text("Exit full screen") }, leadingIcon = { Icon(LtIcons.FullscreenExit, null) },
                onClick = { menu = false; host.navigate(Screen.HOME) }, modifier = Modifier.testTag("exit_fullscreen"))
            if (fullscreen) DropdownMenuItem(text = { Text(if (host.paused) "Resume" else "Pause") }, leadingIcon = { Icon(if (host.paused) LtIcons.Play else LtIcons.Pause, null) },
                onClick = { menu = false; host.setPaused(!host.paused) }, enabled = host.status in listOf("running", "paused"))
            DropdownMenuItem(text = { Text("Screenshot") }, leadingIcon = { Icon(LtIcons.Camera, null) },
                onClick = { menu = false; host.screenshot() }, enabled = host.status in listOf("running", "paused"))
            DropdownMenuItem(text = { Text("Type text…") }, leadingIcon = { Icon(LtIcons.Code, null) },
                onClick = { menu = false; enterText = true }, enabled = host.running, modifier = Modifier.testTag("type_guest_text"))
            if (cellular) {
                DropdownMenuItem(text = { Text("Fake call") }, leadingIcon = { Icon(LtIcons.Phone, null) },
                    onClick = { menu = false; fakeCall = true }, enabled = host.status in listOf("running", "paused"), modifier = Modifier.testTag("fake_call"))
                if (FAKE_SMS_OFFERED) {
                    DropdownMenuItem(text = { Text("Fake SMS") }, leadingIcon = { Icon(LtIcons.Message, null) },
                        onClick = { menu = false; fakeSms = true }, enabled = host.status in listOf("running", "paused"), modifier = Modifier.testTag("fake_sms"))
                }
            }
            DropdownMenuItem(text = { Text("Fake charging") }, leadingIcon = { Icon(LtIcons.Battery, null) },
                onClick = { menu = false; charger = true }, enabled = host.running || host.paused,
                modifier = Modifier.testTag("fake_charging"))
            if (FAKE_BATTERY_OFFERED) {
                DropdownMenuItem(text = { Text("Fake battery") }, leadingIcon = { Icon(LtIcons.Battery, null) },
                    onClick = { menu = false; fakeBattery = true }, enabled = host.status in listOf("running", "paused"), modifier = Modifier.testTag("fake_battery"))
            }
            DropdownMenuItem(text = { Text("Inspect frames") }, leadingIcon = { Icon(LtIcons.Timeline, null) },
                onClick = { menu = false; host.openHitch() }, enabled = host.status in listOf("running", "paused"))
            DropdownMenuItem(text = { Text("Performance overlay: ${host.settings.overlay.label}") }, leadingIcon = { Icon(LtIcons.Speed, null) },
                onClick = {
                    val level = OverlayLevel.entries[(host.settings.overlay.ordinal + 1) % OverlayLevel.entries.size]
                    host.settings.overlay = level
                    if (!fullscreen && level != OverlayLevel.OFF) host.settings.overlayInDeviceView = true
                })
            DropdownMenuItem(text = { Text("Settings") }, leadingIcon = { Icon(Icons.Filled.Settings, null) },
                onClick = { menu = false; host.navigate(Screen.SETTINGS) })
            if (fullscreen) {
                HorizontalDivider()
                DropdownMenuItem(text = { Text(if (host.status == "stopping") "Force stop" else "Stop", color = LtColors.Danger) }, leadingIcon = { Icon(LtIcons.Stop, null, tint = LtColors.Danger) },
                    onClick = { menu = false; onStop() }, enabled = host.sessionOwned)
            }
        }
    }
}

@Composable
private fun ChargingDialog(host: GuestHost, onDismiss: () -> Unit) {
    val state = host.chargerState
    AlertDialog(onDismissRequest = onDismiss, modifier = DialogTags,
        title = { Text("Fake charging") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Unplugging may disconnect USB services in iOS. Your Android battery is unaffected.",
                    style = MaterialTheme.typography.bodyMedium)
                when (state) {
                    -1 -> Text("Charging control is unavailable for this device.")
                    0 -> Text("Waiting for the device…")
                    else -> {
                        if (state < 0) Text("Could not change the cable connection.", color = LtColors.Danger)
                        Ios6Segmented(listOf("Off", "On"), when (state) { 1 -> 1; 2 -> 0; else -> -1 }, {
                            if (state != (if (it == 1) 1 else 2)) host.setCharging(it == 1)
                            onDismiss()
                        }, tags = mapOf(0 to "charger_off", 1 to "charger_on"))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } })
}

@Composable
private fun TypeTextDialog(host: GuestHost, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, modifier = DialogTags,
        title = { Text("Type into iOS", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column {
                Text("Enter text for the field currently focused on the device.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = false,
                    placeholder = { Text("Text") }, modifier = Modifier.fillMaxWidth().testTag("guest_text_field"))
            }
        },
        confirmButton = { TextButton(onClick = { host.typeText(text); onDismiss() }, enabled = text.isNotEmpty(), modifier = Modifier.testTag("guest_text_send")) { Text("Send") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

/** A guest hardware button: pressed while held, so press-and-hold gestures (power off) work. */
@Composable
private fun HardwareKey(icon: ImageVector, label: String, id: Int, host: GuestHost, enabled: Boolean, onInteract: () -> Unit, tag: String) {
    val haptic = LocalHapticFeedback.current
    Box(Modifier.size(48.dp).clip(CircleShape)
        .drawWithCache {
            val metal = Brush.verticalGradient(listOf(Color(0xFF6E6E72), Color(0xFF2A2A2E), Color(0xFF101012)))
            onDrawBehind {
                drawCircle(metal)
                drawCircle(Color.White.copy(alpha = 0.45f), radius = size.minDimension * 0.47f, style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
                drawCircle(Color.White.copy(alpha = 0.12f), radius = size.minDimension * 0.30f, style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
            }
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
        .drawWithCache {
            onDrawBehind {
                drawCircle(Color.White.copy(alpha = 0.06f))
                drawCircle(Color.White.copy(alpha = 0.18f), radius = size.minDimension * 0.47f, style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
            }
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
        .drawWithCache {
            val well = Brush.radialGradient(listOf(Color(0xFF2C2C30), Color(0xFF0A0A0C)))
            onDrawBehind {
                drawCircle(well)
                drawCircle(Color.White.copy(alpha = 0.30f), radius = size.minDimension * 0.475f, style = androidx.compose.ui.graphics.drawscope.Stroke(1.2f))
            }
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
