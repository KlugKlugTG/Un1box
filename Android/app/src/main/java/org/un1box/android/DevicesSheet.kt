package org.un1box.android

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The device library, as an iOS 6 sheet: a blue title bar with Done, a lacquered white table of
 * devices, and the Add device row at the bottom. Renaming and deleting are iOS 6 alert sheets.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun DevicesSheet(host: GuestHost, onDismiss: () -> Unit) {
    var renaming by remember { mutableStateOf<DeviceSummary?>(null) }
    var deleting by remember { mutableStateOf<DeviceSummary?>(null) }
    // Android 11+ refuses the Android/data path to the folder picker entirely, so the grant goes
    // through HyperHLE's own documents-provider folder (see HyperHleFolderContract).
    val hyperHle = rememberHyperHleBridge()
    // The drawer shows each IPA's own icon and bundle name, so the ZIPs are read off the main thread.
    var hyperhleApps by remember { mutableStateOf<List<HyperHleApp>>(emptyList()) }
    var hyperhleLoading by remember { mutableStateOf(true) }
    LaunchedEffect(hyperHle.revision) {
        hyperhleLoading = true
        hyperhleApps = withContext(Dispatchers.IO) { hyperHle.apps() }
        hyperhleLoading = false
    }
    val hyperhleTreeGranted = remember(hyperHle.revision) { hyperHle.hasFolder() }
    var removingApp by remember { mutableStateOf<HyperHleApp?>(null) }
    BackHandler(onBack = onDismiss)
    // Whichever of the two knows the phone's own bar, the sheet keeps its floor above it: the
    // dialog window reports the inset but lays its content out underneath it, and the activity's
    // own measurement is there for the windows that report nothing at all. Subtracting one from the
    // other put the Add device row back under the system buttons, so the larger of the two wins.
    val windowBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val systemBottom = maxOf(windowBottom, LocalIosBottomInset.current)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }.background(Color.Black.copy(alpha = 0.35f))
            .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { onDismiss() },
            contentAlignment = Alignment.BottomCenter) {
            // Hug the rows, and only grow to the screen minus the phone's own bar when the library
            // is long: with two devices a fixed height left a large blank pane under them.
            Column(Modifier.fillMaxWidth().heightIn(max = (maxHeight - systemBottom).coerceAtLeast(240.dp))
                .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                .background(Ios6.page(Ios6.isDark()))
                .ios6Pinstripe(Ios6.isDark())
                .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {}
                .testTag("devices_sheet")) {
                Ios6NavBar("Devices", end = { Ios6BarButton(label = "Done", onClick = onDismiss) })
                if (host.active) Text("Stop ${host.selected?.name ?: "the running device"} to switch to or add another.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                LazyColumn(Modifier.weight(1f, fill = false).padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp)) {
                    items(host.devices, key = { it.id }) { device ->
                        // A running device's record is marked in use, which is not a crash to recover from.
                        val runningHere = host.active && device.selected
                        DeviceRow(device, switchable = !host.active && !host.busy, editable = !runningHere,
                            needsRecovery = device.dirty && !runningHere,
                            onSelect = { host.selectDevice(device.id); onDismiss() },
                            onDetails = { host.openDetails(device) }, onRename = { renaming = device }, onDelete = { deleting = device },
                            exportable = !runningHere && !host.busy && host.transfer == null,
                            onExport = { onDismiss(); host.exportDevice(device) })
                    }
                    item {
                        var addMenu by remember { mutableStateOf(false) }
                        val canImport = !host.busy && host.transfer == null
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)
                            .ios6Lacquer(RoundedCornerShape(10.dp), Ios6.GrayButtonTop, Ios6.GrayButtonBottom, Ios6.GrayButtonEdge)
                            .clickable(enabled = !host.busy && !host.active) { onDismiss(); host.addDevice() }
                            .padding(12.dp).testTag("add_device").alpha(if (host.active) 0.4f else 1f),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(40.dp).ios6Lacquer(RoundedCornerShape(9.dp), Ios6.ButtonTop, Ios6.ButtonBottom, Ios6.ButtonEdge),
                                contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.Add, null, tint = Color.White)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                // The Add row is silver lacquer in both themes, so both labels are the dark ink.
                                Text("Add device", style = MaterialTheme.typography.titleSmall, color = Ios6.Ink)
                                Text("From an IPSW, or a device image you have", style = MaterialTheme.typography.bodySmall,
                                    color = Ios6.Ink.copy(alpha = 0.66f))
                            }
                            Box {
                                IconButton(onClick = { addMenu = true }, modifier = Modifier.testTag("add_device_more")) {
                                    Icon(Icons.Filled.MoreVert, "More ways to add a device", tint = Ios6.Ink)
                                }
                                DropdownMenu(addMenu, { addMenu = false }) {
                                    DropdownMenuItem(text = { Text("Import device") }, leadingIcon = { Icon(LtIcons.Download, null) }, enabled = canImport,
                                        onClick = { addMenu = false; onDismiss(); host.importDevice() }, modifier = Modifier.testTag("import_device"))
                                }
                            }
                        }
                    }
                }
                if (host.settings.executionMode == ExecutionMode.HYPERHLE) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
                        Text("HyperHLE Reborn", style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, bottom = 4.dp).testTag("hyperhle_section"))
                        // Straight into HyperHLE: no IPA to choose, nothing to hand over first.
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)
                            .ios6Lacquer(RoundedCornerShape(10.dp), Ios6.GrayButtonTop, Ios6.GrayButtonBottom, Ios6.GrayButtonEdge)
                            .clickable { hyperHle.open() }
                            .padding(12.dp).testTag("launch_hyperhle_devices"),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(40.dp).ios6Lacquer(RoundedCornerShape(9.dp), Ios6.ButtonTop, Ios6.ButtonBottom, Ios6.ButtonEdge),
                                contentAlignment = Alignment.Center) {
                                Icon(LtIcons.Play, null, tint = Color.White)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Open HyperHLE Reborn", style = MaterialTheme.typography.titleSmall, color = Ios6.Ink)
                                Text("Launches the external app on its own, no IPA needed", style = MaterialTheme.typography.bodySmall,
                                    color = Ios6.Ink.copy(alpha = 0.66f))
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)
                            .ios6Lacquer(RoundedCornerShape(10.dp), Ios6.GrayButtonTop, Ios6.GrayButtonBottom, Ios6.GrayButtonEdge)
                            .clickable { hyperHle.start() }
                            .padding(12.dp).testTag("open_hyperhle_devices"),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(40.dp).ios6Lacquer(RoundedCornerShape(9.dp), Ios6.ButtonTop, Ios6.ButtonBottom, Ios6.ButtonEdge),
                                contentAlignment = Alignment.Center) {
                                Icon(LtIcons.Play, null, tint = Color.White)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Open IPA in HyperHLE", style = MaterialTheme.typography.titleSmall, color = Ios6.Ink)
                                Text("Hands the chosen IPA to the external HyperHLE-Reborn app", style = MaterialTheme.typography.bodySmall,
                                    color = Ios6.Ink.copy(alpha = 0.66f))
                            }
                        }
                        if (!hyperhleTreeGranted) {
                            Row(Modifier.fillMaxWidth().padding(top = 2.dp)
                                .ios6Lacquer(RoundedCornerShape(10.dp), Ios6.GrayButtonTop, Ios6.GrayButtonBottom, Ios6.GrayButtonEdge)
                                .clickable { hyperHle.openFolderPicker() }
                                .padding(12.dp).testTag("hyperhle_grant_folder"),
                                verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(40.dp).ios6Lacquer(RoundedCornerShape(9.dp), Ios6.ButtonTop, Ios6.ButtonBottom, Ios6.ButtonEdge),
                                    contentAlignment = Alignment.Center) {
                                    Icon(LtIcons.Download, null, tint = Color.White)
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("Grant folder access", style = MaterialTheme.typography.titleSmall, color = Ios6.Ink)
                                    Text("Choose HyperHLE in the picker's sidebar, then Use this folder. Android blocks its Android/data path.",
                                        style = MaterialTheme.typography.bodySmall, color = Ios6.Ink.copy(alpha = 0.66f))
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 2.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(if (hyperhleApps.isEmpty()) "Apps" else "Apps (${hyperhleApps.size})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f).testTag("hyperhle_apps_count"))
                            TextButton(onClick = { hyperHle.refresh() }, modifier = Modifier.testTag("hyperhle_apps_refresh").height(32.dp)) {
                                Text("Refresh", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        when {
                            hyperhleLoading -> Text("Loading apps", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 4.dp, top = 2.dp).testTag("hyperhle_apps_loading"))
                            hyperhleApps.isEmpty() -> Text("No apps yet. Pick an IPA above to add it.", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 4.dp, top = 2.dp).testTag("hyperhle_apps_empty"))
                            else -> Column(Modifier.fillMaxWidth().heightIn(max = 200.dp)
                                .verticalScroll(rememberScrollState()).testTag("hyperhle_apps_list")) {
                                // A proper app drawer: four to a row, each with the icon and name its
                                // own bundle carries. A tile opens HyperHLE; hold it to remove the IPA.
                                hyperhleApps.chunked(4).forEach { row ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        row.forEach { app ->
                                            HyperHleAppTile(app, { hyperHle.open() }, { removingApp = app },
                                                Modifier.weight(1f))
                                        }
                                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                    Spacer(Modifier.height(10.dp))
                                }
                            }
                        }
                        if (hyperhleApps.isNotEmpty()) Text("Tap an app to open it, hold it to remove it",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, top = 2.dp).testTag("hyperhle_apps_hint"))
                    }
                }
                Spacer(Modifier.height(systemBottom))
            }
        }
    }
    removingApp?.let { app ->
        AlertDialog(onDismissRequest = { removingApp = null }, modifier = DialogTags, icon = { Icon(Icons.Filled.Delete, null) },
            title = { Text("Remove ${app.label}?", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) },
            text = { Text("It is deleted from HyperHLE's apps folder.") },
            confirmButton = { Button(onClick = { hyperHle.remove(app.fileName); removingApp = null },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.testTag("hyperhle_app_remove_confirm")) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removingApp = null }) { Text("Cancel") } })
    }
    renaming?.let { device -> RenameDialog(device, { renaming = null }) { host.renameDevice(device.id, it); renaming = null } }
    deleting?.let { device ->
        AlertDialog(onDismissRequest = { deleting = null }, modifier = DialogTags, icon = { Icon(Icons.Filled.Delete, null) },
            title = { Text("Delete ${device.name}?", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) },
            text = { Text("Its apps, settings and data are removed from this phone. This can't be undone.") },
            confirmButton = { Button(onClick = { host.deleteDevice(device.id); deleting = null },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error), modifier = Modifier.testTag("confirm_delete")) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } })
    }
}

/**
 * One app in the HyperHLE drawer: the IPA's own icon (or its initial when it has none), its bundle
 * name underneath, and no buttons -- a tap opens HyperHLE and a long press offers to remove it.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun HyperHleAppTile(app: HyperHleApp, onOpen: () -> Unit, onRemove: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.combinedClickable(onClick = onOpen, onLongClick = onRemove)
        .padding(vertical = 4.dp).testTag("hyperhle_app_tile"),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(13.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF8B98A7), Color(0xFF3E4C5A)))),
            contentAlignment = Alignment.Center) {
            val icon = app.icon
            if (icon != null) {
                Image(icon.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(app.label.take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = Color.White)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(app.label, style = MaterialTheme.typography.bodySmall, color = Ios6.Ink, maxLines = 1,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 2.dp))
    }
}

/** One white iOS 6 table row for a device, with its selection mark and its options menu. */
@Composable
private fun DeviceRow(device: DeviceSummary, switchable: Boolean, editable: Boolean, needsRecovery: Boolean,
                      onSelect: () -> Unit, onDetails: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit,
                      exportable: Boolean, onExport: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val dark = Ios6.isDark()
    val fill = when {
        device.selected && dark -> Color(0xFF2A3F5C)
        device.selected -> Color(0xFFDCE8F6)
        else -> Ios6.cell(dark)
    }
    Column {
        Row(Modifier.fillMaxWidth()
            .ios6TableRow(dark = dark, background = fill)
            .clickable(enabled = switchable && !device.selected, onClick = onSelect)
            .padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp).testTag("device_row"),
            verticalAlignment = Alignment.CenterVertically) {
            Box {
                Box(Modifier.size(40.dp).ios6Lacquer(RoundedCornerShape(9.dp), Ios6.ButtonTop, Ios6.ButtonBottom, Ios6.ButtonEdge),
                    contentAlignment = Alignment.Center) {
                    Icon(LtIcons.Phone, null, Modifier.size(20.dp), tint = Color.White)
                }
                // It didn't shut down cleanly: the home screen offers Recover and start.
                if (needsRecovery) Box(Modifier.align(Alignment.BottomEnd).size(18.dp)
                    .background(Color(0xFFD93B30), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Warning, "Needs recovery", Modifier.size(12.dp), tint = Color.White)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(device.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(device.subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // iOS 6 marks the chosen row with a blue tick, not with a badge.
            if (device.selected) Icon(Icons.Filled.Check, "Selected", Modifier.size(20.dp), tint = Ios6.Blue)
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Options for ${device.name}") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Details") }, leadingIcon = { Icon(LtIcons.Info, null) }, onClick = { menu = false; onDetails() },
                        modifier = Modifier.testTag("device_details_item"))
                    DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { menu = false; onRename() })
                    DropdownMenuItem(text = { Text("Export") }, leadingIcon = { Icon(LtIcons.Upload, null) }, enabled = exportable,
                        onClick = { menu = false; onExport() }, modifier = Modifier.testTag("device_export_item"))
                    DropdownMenuItem(text = { Text("Delete") }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, enabled = editable,
                        onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

@Composable
internal fun RenameDialog(device: DeviceSummary, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    // Opens with the whole name selected, so typing replaces it and a tap places the cursor.
    var name by remember { mutableStateOf(TextFieldValue(device.name, TextRange(0, device.name.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val save = { if (name.text.isNotBlank()) onRename(name.text.trim()) }
    AlertDialog(onDismissRequest = onDismiss, modifier = DialogTags, title = { Text("Rename device", style = MaterialTheme.typography.titleMedium) },
        text = {
            OutlinedTextField(name, { if (fitsDeviceName(it.text)) name = it }, singleLine = true, label = { Text("Name") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("rename_field"))
        },
        confirmButton = { TextButton(onClick = save, enabled = name.text.isNotBlank(), modifier = Modifier.testTag("rename_save")) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
