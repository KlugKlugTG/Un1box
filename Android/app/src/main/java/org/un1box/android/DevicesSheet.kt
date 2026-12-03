package org.un1box.android

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.Color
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

/**
 * The device library, as an iOS 6 sheet: a blue title bar with Done, a lacquered white table of
 * devices, and the Add device row at the bottom. Renaming and deleting are iOS 6 alert sheets.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun DevicesSheet(host: GuestHost, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var renaming by remember { mutableStateOf<DeviceSummary?>(null) }
    var deleting by remember { mutableStateOf<DeviceSummary?>(null) }
    val hyperhlePackage = remember { findHyperHlePackage(context) }
    val hyperhleReleasesUrl = "https://github.com/KlugKlugTG/HyperHLE-Reborn/releases/latest"
    var hyperhleRefresh by remember { mutableStateOf(0) }
    val hyperhleApps = remember(hyperhleRefresh) { listHyperHleApps(context) }
    val hyperhleTreeGranted = remember(hyperhleRefresh) { hyperHleTreeUri(context) != null }
    val hyperhleTreeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) {
            if (rememberHyperHleTree(context, tree)) {
                android.widget.Toast.makeText(context, "HyperHLE folder granted", android.widget.Toast.LENGTH_SHORT).show()
                hyperhleRefresh++
            } else {
                android.widget.Toast.makeText(context, "Could not keep folder access", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
    val hyperhleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val pkg = hyperhlePackage
        if (pkg == null) {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(hyperhleReleasesUrl)))
            return@rememberLauncherForActivityResult
        }
        val placed = placeIpaInHyperHle(context, uri)
        if (placed) {
            android.widget.Toast.makeText(context, "Placed in HyperHLE apps", android.widget.Toast.LENGTH_SHORT).show()
            hyperhleRefresh++
        } else if (!hyperhleTreeGranted) {
            android.widget.Toast.makeText(context, "Grant HyperHLE folder access first", android.widget.Toast.LENGTH_LONG).show()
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
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)
                            .ios6Lacquer(RoundedCornerShape(10.dp), Ios6.GrayButtonTop, Ios6.GrayButtonBottom, Ios6.GrayButtonEdge)
                            .clickable { hyperhleLauncher.launch("*/*") }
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
                                .clickable { hyperhleTreeLauncher.launch(null) }
                                .padding(12.dp).testTag("hyperhle_grant_folder"),
                                verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(40.dp).ios6Lacquer(RoundedCornerShape(9.dp), Ios6.ButtonTop, Ios6.ButtonBottom, Ios6.ButtonEdge),
                                    contentAlignment = Alignment.Center) {
                                    Icon(LtIcons.Download, null, tint = Color.White)
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("Grant folder access", style = MaterialTheme.typography.titleSmall, color = Ios6.Ink)
                                    Text("Pick HyperHLE's files folder once so Un1box can add apps to it", style = MaterialTheme.typography.bodySmall,
                                        color = Ios6.Ink.copy(alpha = 0.66f))
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 2.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(if (hyperhleApps.isEmpty()) "Apps" else "Apps (${hyperhleApps.size})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f).testTag("hyperhle_apps_count"))
                            TextButton(onClick = { hyperhleRefresh++ }, modifier = Modifier.testTag("hyperhle_apps_refresh").height(32.dp)) {
                                Text("Refresh", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (hyperhleApps.isEmpty()) {
                            Text("No apps yet. Pick an IPA above to add it.", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 4.dp, top = 2.dp).testTag("hyperhle_apps_empty"))
                        } else {
                            Column(Modifier.fillMaxWidth().heightIn(max = 200.dp)
                                .verticalScroll(rememberScrollState()).testTag("hyperhle_apps_list")) {
                                hyperhleApps.forEach { name ->
                                    Row(Modifier.fillMaxWidth()
                                        .ios6Lacquer(RoundedCornerShape(8.dp), Ios6.GrayButtonTop, Ios6.GrayButtonBottom, Ios6.GrayButtonEdge)
                                        .padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp).testTag("hyperhle_app_row"),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Text(name, style = MaterialTheme.typography.bodySmall, color = Ios6.Ink,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        IconButton(onClick = {
                                            if (removeHyperHleApp(context, name)) {
                                                android.widget.Toast.makeText(context, "Removed $name", android.widget.Toast.LENGTH_SHORT).show()
                                                hyperhleRefresh++
                                            }
                                        }, modifier = Modifier.size(36.dp).testTag("hyperhle_app_remove")) {
                                            Icon(Icons.Filled.Delete, "Remove $name", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    Spacer(Modifier.height(2.dp))
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(systemBottom))
            }
        }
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
