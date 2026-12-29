package org.un1box.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * The Customize page: the colour of the case this app draws the device in -- a black iPad as a
 * red one, a black iPod as a white one. The list is the whole of it, applied as it is tapped and
 * remembered for the next start; the preview above it is the same drawing the device page shows,
 * at a smaller scale and without the guest behind it.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun CustomizationScreen(settings: AppSettings, board: String?, onClose: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var previewPlugged by remember(tab, settings.chargerAnimation) { mutableStateOf(true) }
    val percent = settings.framePercent(board)
    val hardware = settings.hardware3d(board)
    val skin = hardware?.skin ?: DeviceSkin.forBoard(board).withFrame(percent)
    Ios6Page(Modifier.testTag("customization").semantics { testTagsAsResourceId = true }) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Ios6NavBar(title = "Customize", subtitle = "How this app draws the device",
                end = { Ios6BarButton(label = "Close", onClick = onClose) })
            Ios6Segmented(listOf("Device", "Animations"), tab, { tab = it },
                Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                tags = mapOf(0 to "customize_device", 1 to "customize_animations"))
            val previewHeight = minOf(264.dp, LocalConfiguration.current.screenHeightDp.dp * .33f)
            Box(Modifier.fillMaxWidth().height(previewHeight).clip(RoundedCornerShape(6.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center) {
                DevicePreview(skin.withCase(settings.caseColour).withHome(settings.homeColour), hardware,
                    charging = if (tab == 1 && settings.chargerAnimation) previewPlugged else null,
                    lightning = board == DeviceHardware.PHONE_5.board)
            }
            LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (tab == 1) {
                    item(key = "animations") {
                        GlassSurface(Modifier.fillMaxWidth()) {
                            Column {
                                SwitchRow(null, "Charger animation", "Show the cable when iOS connects to power.",
                                    settings.chargerAnimation, tag = "charger_animation",
                                    onChange = { settings.chargerAnimation = it })
                                if (settings.chargerAnimation) {
                                    Ios6BarButton(label = if (previewPlugged) "Preview unplugging" else "Preview charging",
                                        onClick = { previewPlugged = !previewPlugged },
                                        modifier = Modifier.padding(start = 12.dp, bottom = 12.dp))
                                }
                            }
                        }
                    }
                    return@LazyColumn
                }
                item {
                    GlassSurface(Modifier.fillMaxWidth()) {
                        SwitchRow(null, "Enable 3D model", "Drag the frame to rotate. Double-tap to reset.",
                            settings.model3d, tag = "enable_3d_model", onChange = settings::enableModel3d)
                    }
                }
                if (board != null && !settings.usesModel3d(board)) item(key = "frame_$board") {
                    GlassSurface(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("2D frame size", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                Text("$percent%", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text("Reset", Modifier.clickable { settings.setFramePercent(board, 100) }
                                    .padding(start = 16.dp, top = 6.dp, bottom = 6.dp), color = MaterialTheme.colorScheme.primary)
                            }
                            Ios6Slider(percent.toFloat(), { settings.setFramePercent(board, kotlin.math.round(it).toInt()) },
                                Modifier.testTag("frame_size_2d"), valueRange = 25f..125f)
                        }
                    }
                }
                item { SectionLabel("Case colour", top = 0.dp) }
                items(CaseColour.entries.toList(), key = { it.name }) { colour ->
                    CaseRow(colour, colour == settings.caseColour) { settings.caseColour = colour }
                }
                item { SectionLabel("Home button", top = 12.dp) }
                items(HomeColour.entries.toList(), key = { "home_${it.name}" }) { home ->
                    HomeRow(home, settings.caseColour, home == settings.homeColour) { settings.homeColour = home }
                }
                item {
                    Text("Only the drawing changes: the guest is the same firmware in any of them.",
                        Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** One colour, with a swatch of the case it makes: the face as a dot inside the metal edge. */
@Composable
private fun CaseRow(colour: CaseColour, chosen: Boolean, onChoose: () -> Unit) {
    GlassSurface(Modifier.fillMaxWidth().clickable { onChoose() }.testTag("case_${colour.name.lowercase()}")) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Swatch(colour)
            Spacer(Modifier.width(12.dp))
            Text(colour.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal)
            if (chosen) Icon(Icons.Filled.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }
}

/** One choice for the Home button: the button itself as the swatch, in the case the device is wearing. */
@Composable
private fun HomeRow(home: HomeColour, case: CaseColour, chosen: Boolean, onChoose: () -> Unit) {
    GlassSurface(Modifier.fillMaxWidth().clickable { onChoose() }.testTag("home_${home.name.lowercase()}")) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            HomeSwatch(home, case)
            Spacer(Modifier.width(12.dp))
            Text(home.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal)
            if (chosen) Icon(Icons.Filled.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }
}

/** The button as the device draws it, small: the dished well, the metal ring, and the glyph's outline. */
@Composable
private fun HomeSwatch(home: HomeColour, case: CaseColour) {
    val ornament = remember(home, case) { homeOrnament(home, case) }
    val well = remember(ornament) { Brush.radialGradient(ornament.well) }
    val ring = remember(ornament) { Brush.sweepGradient(ornament.ring) }
    Box(Modifier.size(30.dp)
        .background(well, CircleShape)
        .border(BorderStroke(1.5.dp, ring), CircleShape),
        contentAlignment = Alignment.Center) {
        Box(Modifier.size(11.dp).border(BorderStroke(1.dp, ornament.glyph), RoundedCornerShape(3.dp)))
    }
}

@Composable
private fun Swatch(colour: CaseColour) {
    // The original is the skin's own black-on-chrome; the swatch says so with grey rather than a
    // colour of its own, and the row's name carries the meaning.
    val rim = if (colour.rim.isEmpty()) listOf(Color(0xFF9EA0A6), Color(0xFF43454B))
    else listOf(colour.rim.first(), colour.rim.last())
    val face = if (colour == CaseColour.ORIGINAL) Color(0xFF1B1C1F) else colour.face
    Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp))
        .background(Brush.linearGradient(rim), RoundedCornerShape(8.dp)).padding(4.dp)) {
        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(5.dp)).background(face))
    }
}

/** The device, in a case, as a picture: the device page's own drawing with nothing behind the panel. */
@Composable
private fun DevicePreview(skin: DeviceSkin, hardware: DeviceHardware?, charging: Boolean?, lightning: Boolean) {
    val travel = if (charging != null) rememberCableTravel(charging) else null
    val modifier = if (charging != null) Modifier.padding(bottom = 48.dp) else Modifier
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val room = DEVICE_MARGIN
        val scale = minOf(maxWidth.value / (skin.width + 2 * room), maxHeight.value / (skin.height + 2 * room))
        if (hardware != null) DeviceModel(hardware, skin, scale, null, Modifier, preview = true, charging = travel) {
            Box(it.background(Color.Black))
        } else {
            if (travel != null) ChargerCable(travel, lightning, skin, scale)
            DeviceBody(skin, scale, null, Modifier, controls = false) { screen ->
                Box(screen.background(Color.Black))
            }
        }
    }
}
