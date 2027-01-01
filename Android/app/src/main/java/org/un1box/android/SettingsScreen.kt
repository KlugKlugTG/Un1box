package org.un1box.android

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp

/**
 * Every setting, grouped the way a person thinks about them: what the device does, how it
 * sounds, how it looks, what it costs to run. Each group is one pane of glass with a quiet
 * label above it, so a long list still reads as a handful of sections.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun SettingsScreen(host: GuestHost, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val s = host.settings
    val context = LocalContext.current
    var headphonesInfo by remember { mutableStateOf(false) }
    var archiveDateOpen by remember { mutableStateOf(false) }
    var archiveDateText by remember { mutableStateOf("") }
    if (headphonesInfo) AlertDialog(onDismissRequest = { headphonesInfo = false }, icon = { Icon(LtIcons.Headphones, null) },
        title = { Text("Headphones or speaker", style = MaterialTheme.typography.titleMedium) },
        text = { Text("With headphones, iOS plays games and music in stereo, unchanged.\n\n" +
            "On the speaker, iOS reshapes the sound for the device's small built-in speaker: mono, with the bass cut and a limiter to protect it. " +
            "That processing runs on the emulated CPU, so games run a little slower, and the sound is closer to an old iPod's speaker than to your phone's.\n\n" +
            "Headphones also turn off the speaker's protection limiter. Some games count on it to keep loud sounds in check and can sound distorted without it; " +
            "if a game crackles or clips, switch this off and restart the device.") },
        confirmButton = { TextButton(onClick = { headphonesInfo = false }) { Text("OK") } })
    if (archiveDateOpen) {
        // The archive is served on one day: a typo would leave the guest looking at 404s, so it is checked here, with
        // the proxy's own rule (a real day, from 1996 to today), before it is saved.
        val typed = archiveDateText.trim()
        val valid = GuestNetwork.validDate(typed)
        AlertDialog(onDismissRequest = { archiveDateOpen = false }, icon = { Icon(LtIcons.Signal, null) },
            title = { Text("Archive date", style = MaterialTheme.typography.titleMedium) },
            text = {
                Column {
                    Text("The day the archive shows, as YYYY-MM-DD, from 1996 to today.",
                        style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(typed, { archiveDateText = it }, singleLine = true,
                        isError = typed.isNotEmpty() && !valid, label = { Text("YYYY-MM-DD") })
                }
            },
            confirmButton = {
                TextButton(enabled = valid, onClick = {
                    s.networkArchiveDate = typed
                    archiveDateOpen = false
                    EngineService.applyNetwork(context)
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { archiveDateOpen = false }) { Text("Cancel") } })
    }
    Ios6Page(Modifier.semantics { testTagsAsResourceId = true }) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Ios6NavBar("Settings",
                start = { Ios6BackButton("Back", onBack, tag = "settings_back") })
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).testTag("settings")) {
                SettingsGroup("Language") {
                    // Four languages in one row: the segmented labels drop the row's indent
                    // and use the smaller label style, and the follow-system one is the short
                    // "Auto"/"Авто"/"自动" (a sentence-long name is cut mid-word here).
                    ChoiceRow(LtIcons.Info, "Language", UiLanguage.entries, s.language, { it.label },
                        "Applies to the whole app", tag = "ui_language", compact = true) {
                        s.language = it; I18n.choose(it); (context as? Activity)?.recreate()
                    }
                }
                SettingsGroup("Controls") {
                    SwitchRow(LtIcons.Tilt, "Tilt controls", "Your phone's motion sensors move the device's accelerometer", s.tilt, "tilt_toggle") { s.tilt = it; host.applySettings() }
                    SwitchRow(LtIcons.VolumeUp, "Phone volume keys control the device", "Off, they set your phone's volume as usual; the device's own volume buttons are on screen", s.volumeKeys) { s.volumeKeys = it }
                    SwitchRow(LtIcons.TouchApp, "Haptic feedback", "A tap when you press Home, Sleep/Wake or volume", s.haptics) { s.haptics = it }
                    SwitchRow(LtIcons.Vibrate, "Vibration", "Your phone vibrates when the device's own vibration motor runs", s.vibration, "vibration_toggle") { s.vibration = it; host.applySettings() }
                    SwitchRow(LtIcons.Camera, "Screenshot button", "Show Screenshot in the session dock on the home screen", s.screenshotButton, "screenshot_dock_toggle") { s.screenshotButton = it }
                }
                SettingsGroup("Audio") {
                    SwitchRow(LtIcons.Headphones, "Headphones plugged in", "Stereo sound, as through the headphone jack; off plays through the device's speaker. Applies the next time the device starts",
                        s.headphones, "headphones_toggle", info = { headphonesInfo = true }) { s.headphones = it }
                    SwitchRow(LtIcons.Mic, "Microphone", "This phone's microphone becomes the device's input, for Voice Memos, Shazam and anything else that records; iOS asks inside the device the first time an app records. Android asks for the microphone permission when you turn this on",
                        host.microphone, "microphone_toggle") { host.useMicrophone(it) }
                    if (host.microphone && host.microphoneStatus.isNotEmpty()) Text(host.microphoneStatus,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp).testTag("microphone_status"))
                }
                SettingsGroup("Connection") {
                    val device = host.selected
                    val carrierSubtitle = when {
                        device == null -> "Select an iPhone first"
                        !device.cellular -> "${device.model} has no cellular modem"
                        else -> host.carrier.settings?.summary ?: "Network name, signal and SIM card"
                    }
                    ActionRow(LtIcons.Signal, "Carrier", carrierSubtitle, enabled = device?.cellular == true, tag = "carrier_row") {
                        host.navigate(Screen.CARRIER)
                    }
                }
                SettingsGroup("Camera") {
                    val supported = host.selected?.board in experimentalCameraBoards
                    SwitchRow(LtIcons.Camera, "Experimental camera",
                        if (supported) "Use the Android camera when an iOS app opens it. Applies on the next start."
                        else "Available on iPod touch 4G and iPhone 4.",
                        host.camera, "camera_toggle", enabled = supported || host.camera) { host.useCamera(it) }
                    if (supported && host.camera) {
                        ChoiceRow(LtIcons.Camera, "Camera rotation", listOf(0, 90, 180, 270), s.cameraRotation,
                            { "$it°" }, "Applies on the next start.") { s.cameraRotation = it }
                        if (host.cameraStatus.isNotEmpty()) Text(host.cameraStatus,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp).testTag("camera_status"))
                    }
                }
                SettingsGroup("Display") {
                    ChoiceRow(LtIcons.Palette, "Theme", ThemeMode.entries, s.theme, { it.label }) { s.theme = it }
                    val scalingSummary = s.scaling.label +
                        (s.realPxPerMm(host.selected?.board)?.let { " · real size" }
                            ?: if (s.scaling == ScreenScaling.PIXEL_PERFECT && s.integerScale > 0) " · ${s.integerScale}×" else "")
                    ActionRow(LtIcons.Layers, "Screen scaling", scalingSummary, tag = "screen_scaling") { host.navigate(Screen.SCREEN_SCALING) }
                    SwitchRow(LtIcons.Play, "Unpause when you return", "iOS pauses while Un1box is in the background, unless apps are installing. On, it carries on when you come back; off, it waits for you to tap Resume", s.autoResume) { s.autoResume = it }
                }
                SettingsGroup("Network") {
                    // The guest never sees a NAT: its only way out is the app's proxy on a private socket, so the mode
                    // decides everything the guest can reach (docs/NETWORK.md). Read when the device starts.
                    ChoiceRow(LtIcons.Signal, "Internet", GuestNetworkMode.entries, s.networkMode, { it.label },
                        "Through Un1box's own proxy: the live web, or a dated capture of it. Off, nothing leaves the guest. Applies at once.",
                        tag = "network_mode") {
                        s.networkMode = it
                        if (it == GuestNetworkMode.ARCHIVE && s.networkArchiveDate.isEmpty())
                            s.networkArchiveDate = GuestNetwork.DEFAULT_DATE
                        EngineService.applyNetwork(context)
                    }
                    if (s.networkMode == GuestNetworkMode.ARCHIVE)
                        ActionRow(LtIcons.Signal, "Archive date",
                            s.networkArchiveDate.ifEmpty { GuestNetwork.DEFAULT_DATE }, tag = "network_date") {
                            archiveDateText = s.networkArchiveDate.ifEmpty { GuestNetwork.DEFAULT_DATE }
                            archiveDateOpen = true
                        }
                    SwitchRow(LtIcons.Signal, "Local network", "Let the guest reach devices on your own network, such as a NAS. Off, the proxy is the only thing it can reach.", s.networkLocalNetwork, "network_local") { s.networkLocalNetwork = it }
                }
                SettingsGroup("Performance") {
                    SwitchRow(LtIcons.Speed, "Fewer pauses when opening iOS apps", "Skips large emulator-code cleanups after app changes. Uses more RAM and may slightly lower steady-state game speed; applies after restarting the emulated iPhone.", s.reduceAppSwitchPauses, "reduce_app_switch_pauses") { s.reduceAppSwitchPauses = it }
                }
                // Not offered while ANGLE_PROVIDER_OFFERED is false: the staging, the permit, the
                // stored preference and this row are all that has to come back together.
                val graphicsProviders = if (s.angleProviderBundled && ANGLE_PROVIDER_OFFERED) GraphicsProvider.entries else listOf(GraphicsProvider.PLATFORM)
                if (ANGLE_PROVIDER_OFFERED) SettingsGroup("Graphics") {
                    ChoiceRow(LtIcons.Chip, "GPU driver", graphicsProviders, s.graphicsProvider, { it.label },
                        if (s.angleProviderBundled)
                            "Native GLES runs the guest on Android's own GPU driver. ANGLE runs it on the translator this build carries: it can help or hurt, and it applies on the next fresh guest start."
                        else
                            "This build carries no bundled ANGLE provider, so Android's GPU driver is the only choice.",
                        tag = "graphics_provider") { s.graphicsProvider = it }
                }
                SettingsGroup("Performance overlay") {
                    ChoiceRow(LtIcons.Speed, "Detail", OverlayLevel.entries, s.overlay, { it.label }, tag = "overlay_level") { s.overlay = it }
                    if (s.overlay != OverlayLevel.OFF) {
                        OverlayPreview(host)
                        ChoiceRow(null, "Graph", OverlayGraph.entries, s.overlayGraph, { it.label }) { s.overlayGraph = it }
                        ChoiceRow(null, "Position", OverlayCorner.entries, s.overlayCorner, { it.glyph }, s.overlayCorner.label) { s.overlayCorner = it }
                        Column(Modifier.padding(start = 54.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)) {
                            Text("Background", style = MaterialTheme.typography.bodyLarge)
                            Slider(s.overlayOpacity, { s.overlayOpacity = it }, valueRange = 0f..0.9f)
                        }
                        SwitchRow(null, "Show in device view", "Also show it on the drawn device, not only in full screen", s.overlayInDeviceView) { s.overlayInDeviceView = it }
                    }
                }
                SettingsGroup("Diagnostics") {
                    SwitchRow(LtIcons.Timeline, "Inspect button", "A button that pauses iOS and opens the frame inspector, to pick apart a hitch you just saw", s.hitchButton, "hitch_toggle") { s.hitchButton = it }
                    SwitchRow(LtIcons.Chip, "Detailed frame timing", "Records each frame's guest CPU, GL and lock time so the overlay and inspector can explain slow frames. Costs about 6% speed while on.", s.detailedTiming, "detailed_timing") { s.detailedTiming = it; host.applySettings() }
                    SwitchRow(LtIcons.Speed, "Present on a worker", "The frame copy into the guest's surface runs on a worker thread. Off copies it on the CPU instead, which can be steadier when the guest is waiting most of its frame anyway. Applies at the next guest start.", host.presentAsync, "present_async") { host.usePresentAsync(it) }
                    SwitchRow(LtIcons.Timeline, "Faithful scaler timing", "The frame block models a transfer's full hardware span (3 ms for a full screen), which the guest waits for as emulated time. Off ends a transfer when its pixels are written, which takes that span out of every frame the display pipeline shows. Applies at the next guest start.", host.faithfulScaler, "faithful_scaler") { host.useFaithfulScaler(it) }
                    if (!s.detailedTiming) ActionRow(LtIcons.Save, if (host.profileRecording) "Stop profile recording" else "Record a profile",
                        if (host.profileRecording) host.profileNotice.ifEmpty { "Recording…" } else "Capture engine timing for the app on screen, for tools/perf/profile.py",
                        enabled = !host.profileBusy && (host.running || host.profileRecording), tag = "profile_capture") { host.toggleProfile() }
                    ActionRow(LtIcons.Save, "Export logs",
                        if (host.logsBusy) "Collecting logs…" else "Device logs, engine logs and the last crash, as one zip file",
                        enabled = !host.logsBusy, tag = "export_logs") { host.exportLogs() }
                }
                SettingsGroup("Files") {
                    SendFilesAction(host)
                }
                SettingsGroup("Device") {
                    if (host.selected != null && !host.active) ActionRow(LtIcons.History, "Recover retained state",
                        "Start ${host.selected?.name} from its saved data after an unclean shutdown, keeping diagnostics", enabled = !host.busy, tag = "recover_guest") { host.recover(); onBack() }
                    ActionRow(LtIcons.Puzzle, "Update guest tools", host.selected?.let { "Install a newer .itpack into ${it.name}; it applies at the next start" } ?: "Select a device first",
                        enabled = host.selected != null && !host.active && !host.busy) { host.pickGuestTools() }
                    ActionRow(LtIcons.Download, "Prepare from an IPSW", "Choose a device and iOS version; Un1box downloads Apple's firmware and builds it here",
                        enabled = !host.active && !host.busy) { host.openPreparation() }
                }
                SettingsGroup("About") {
                    ActionRow(LtIcons.Info, "Un1box ${BuildConfig.VERSION_NAME}", "Classic iOS for Android") {}
                    ActionRow(LtIcons.Code, "Source code", "github.com/KlugKlugTG/Un1box") {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/KlugKlugTG/Un1box")))
                    }
                    ActionRow(LtIcons.File, "Open source licenses", null, tag = "open_licenses") { host.openLicenses() }
                }
                Spacer(Modifier.height(28.dp))
            }
            // The app's destinations stay reachable from here, so Settings is a page and not a trap.
            LtNavBar(Screen.SETTINGS, host::navigate)
        }
    }
}

/** One section: a quiet label, then a pane of glass holding its rows. */
@Composable
internal fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    SectionLabel(title)
    GlassSurface(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), content = content)
    }
}

/** The leading glyph of a row, on the blue lacquered tile iOS 6 puts in Settings. */
@Composable
private fun RowIcon(icon: ImageVector?, alpha: Float = 1f) {
    if (icon != null) {
        Box(Modifier.size(30.dp).ios6Lacquer(RoundedCornerShape(7.dp), Ios6.ButtonTop, Ios6.ButtonBottom, Ios6.ButtonEdge).alpha(alpha),
            contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(18.dp), tint = Color.White)
        }
        Spacer(Modifier.width(12.dp))
    } else Spacer(Modifier.width(42.dp))
}

@Composable
internal fun SwitchRow(icon: ImageVector?, title: String, subtitle: String?, checked: Boolean, tag: String? = null,
                       info: (() -> Unit)? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val alpha = if (enabled) 1f else 0.4f
    Column {
        Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }.padding(horizontal = 12.dp, vertical = 10.dp).alpha(alpha),
            verticalAlignment = Alignment.CenterVertically) {
            RowIcon(icon)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            if (info != null) IconButton(onClick = info) { Icon(LtIcons.Info, "About this setting", tint = MaterialTheme.colorScheme.primary) }
            else Spacer(Modifier.width(10.dp))
            Ios6Switch(checked, onChange, enabled = enabled, tag = tag)
        }
        Ios6Separator(inset = if (icon != null) 54.dp else 12.dp)
    }
}

@Composable
private fun <T> ChoiceRow(icon: ImageVector?, title: String, options: List<T>, selected: T, label: (T) -> String,
                          subtitle: String? = null, tag: String? = null, compact: Boolean = false, onSelect: (T) -> Unit) {
    Column {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RowIcon(icon)
                Column {
                    Text(title, style = MaterialTheme.typography.bodyLarge)
                    subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            Spacer(Modifier.height(8.dp))
            Ios6Segmented(options.map(label), options.indexOf(selected).coerceAtLeast(0),
                { onSelect(options[it]) }, Modifier.padding(start = if (compact) 0.dp else 42.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
                compact = compact)
        }
        Ios6Separator(inset = if (icon != null) 54.dp else 12.dp)
    }
}

@Composable
internal fun ActionRow(icon: ImageVector?, title: String, subtitle: String?, enabled: Boolean = true, tag: String? = null, onClick: () -> Unit) {
    val alpha = if (enabled) 1f else 0.4f
    Column {
        Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .padding(horizontal = 12.dp, vertical = 12.dp).alpha(alpha), verticalAlignment = Alignment.CenterVertically) {
            RowIcon(icon)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Ios6Chevron()
        }
        Ios6Separator(inset = if (icon != null) 54.dp else 12.dp)
    }
}

/** The overlay as it will look, over a stand-in screen, with live numbers when iOS is running. */
@Composable
private fun OverlayPreview(host: GuestHost) {
    val s = host.settings
    val sample = if (host.running && host.perf.fps > 0) host.perf else remember {
        PerfSnapshot(fps = 59f, frameMs = 16.9f, lowFps = 48f, maxFrameMs = 24.1f, presentMs = 0.4f, latencyMs = 3.2f, vcpuPercent = 86f,
            vcpuCore = 7, vcpuMHz = 2840, workerPercent = 131f, pssMiB = 412f,
            storage = StorageRates(184.0 * 1024, 14.0, 42.0 * 1024, 6.0, 2.0, 9.0, 140.0),
            glMsPerFrame = 3.1f, bqlMsPerFrame = 0.3f, runPercent = 82f,
            intervals = FloatArray(160) { i -> 16.7f + (if (i % 37 == 0) 18f else 0f) + (i % 5) * 0.4f }, detailedAvailable = s.detailedTiming)
    }
    Box(Modifier.padding(start = 54.dp, end = 16.dp, top = 4.dp, bottom = 8.dp).fillMaxWidth()
        .height(when (s.overlay) { OverlayLevel.FULL -> 238.dp; OverlayLevel.COMPACT -> 72.dp; else -> 48.dp })
        .clip(RoundedCornerShape(14.dp)).background(Color(0xFF1B3A4B)).testTag("overlay_preview")) {
        PerformanceOverlay(sample, s.overlay, s.overlayGraph, s.overlayOpacity, s.detailedTiming,
            Modifier.align(Alignment.of(s.overlayCorner)).padding(8.dp))
    }
}
