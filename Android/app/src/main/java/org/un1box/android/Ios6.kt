package org.un1box.android

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// Shared navigation and controls. Existing entry points preserve layout and test tags.

/**
 * The phone's own bottom bar, in pixels of padding, measured in the activity's window. A Dialog
 * gets a window of its own and reports no insets there, so a sheet drawn in one reads this to
 * keep its last row off the system buttons instead of under them.
 */
internal val LocalIosBottomInset = compositionLocalOf { 0.dp }

// Shared flat surfaces.

internal fun Modifier.ios6Pinstripe(dark: Boolean): Modifier = background(Ios6.page(dark))

internal fun Modifier.ios6Lacquer(shape: Shape, top: Color, bottom: Color, edge: Color, gloss: Float = 1f): Modifier =
    clip(shape).background(androidx.compose.ui.graphics.lerp(top, bottom, if (gloss > 0.4f) 0.7f else 0.9f))
        .border(1.dp, edge.copy(alpha = edge.alpha * 0.28f), shape)

@Composable
internal fun Modifier.ios6CellLacquer(shape: Shape = RoundedCornerShape(14.dp), selected: Boolean = false,
                                     gloss: Float = 0.18f): Modifier {
    val colors = MaterialTheme.colorScheme
    return clip(shape).background(if (selected) colors.primaryContainer else colors.surface)
        .border(1.dp, colors.outlineVariant, shape)
}

// ---------------------------------------------------------------- pages and chrome

/** Background and system inset for app pages. */
@Composable
internal fun Ios6Page(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val dark = Ios6.isDark()
    Box(modifier.fillMaxSize().ios6Pinstripe(dark)) {
        content()
        Ios6StatusStrip()
    }
}

/** Device stage background. */
@Composable
internal fun Ios6WallpaperPage(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        content()
        Ios6StatusStrip()
    }
}

/**
 * iOS 6's status bar is a black band with white glyphs above every page, even a light one. The
 * page content is inset below it; this only paints the band, and only when the system shows one.
 */
@Composable
private fun BoxScope.Ios6StatusStrip() {
    Box(Modifier.align(Alignment.TopCenter).fillMaxWidth()
        .windowInsetsTopHeight(WindowInsets.statusBars).background(Color.Black))
}

/** Title, subtitle and optional actions. */
@Composable
internal fun Ios6NavBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    start: (@Composable RowScope.() -> Unit)? = null,
    end: (@Composable RowScope.() -> Unit)? = null,
    dark: Boolean = Ios6.isDark(),
) {
    val colors = MaterialTheme.colorScheme
    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
        Row(modifier.fillMaxWidth().heightIn(min = if (subtitle != null) 58.dp else 48.dp)
            .background(colors.surface).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            start?.invoke(this)
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                subtitle?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
            end?.invoke(this)
        }
    }
}

/** Compact navigation action. */
@Composable
internal fun Ios6BarButton(
    icon: ImageVector? = null,
    label: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tag: String? = null,
    destructive: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val shape = RoundedCornerShape(12.dp)
    val colors = MaterialTheme.colorScheme
    val fill = when {
        destructive -> colors.errorContainer
        pressed -> colors.primaryContainer
        else -> colors.surfaceVariant
    }
    val ink = if (destructive) colors.onErrorContainer else colors.onSurface
    Row(modifier.heightIn(min = 40.dp).clip(shape).background(fill)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .semantics { contentDescription = label ?: "Button"; role = Role.Button }
            .padding(horizontal = if (label == null) 8.dp else 9.dp, vertical = 5.dp)
            .alpha(if (enabled) 1f else 0.65f),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(if (label == null) 20.dp else 16.dp), tint = ink)
        }
        if (label != null) {
            if (icon != null) Spacer(Modifier.width(5.dp))
            Text(label, style = MaterialTheme.typography.labelMedium.copy(color = ink, fontWeight = FontWeight.SemiBold),
                maxLines = 1)
        }
    }
}

@Composable
internal fun Ios6BackButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
                            enabled: Boolean = true, tag: String? = null) {
    Ios6BarButton(icon = Icons.AutoMirrored.Filled.ArrowBack, label = label, onClick = onClick,
        modifier = modifier, enabled = enabled, tag = tag)
}

/**
 * The heading above a group of rows. iOS 6 grouped tables do not draw a chrome bar here: the
 * heading is ordinary 13 pt grey text printed on the page, and the white group below it is the
 * only boundary. A lacquered bar on every section turns a settings list into a stack of widgets.
 */
@Composable
internal fun Ios6GroupHeader(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 5.dp),
        style = MaterialTheme.typography.labelMedium.copy(
            color = if (Ios6.isDark()) Color(0xFF9A9AA1) else Color(0xFF4C566A),
            fontWeight = FontWeight.SemiBold),
        maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** A hairline separator, inset where iOS starts it (under the text, not under the icon). */
@Composable
internal fun Ios6Separator(modifier: Modifier = Modifier, inset: Dp = 0.dp, dark: Boolean = Ios6.isDark()) {
    Box(modifier.fillMaxWidth().padding(start = inset).height(1.dp).background(Ios6.separator(dark)))
}

/**
 * One row of a grouped table: white paper, a single hairline at the bottom, and no card, border
 * or gloss of its own. Lists in iOS 6 are tables; a column of separately rounded tiles is a web
 * dashboard wearing a theme.
 */
@Composable
internal fun Modifier.ios6TableRow(dark: Boolean = Ios6.isDark(), separator: Boolean = true,
                                   inset: Dp = 12.dp,
                                   background: Color = Ios6.cell(dark)): Modifier =
    this.background(background).drawWithCache {
        onDrawBehind {
            if (separator) drawLine(Ios6.separator(dark), Offset(inset.toPx(), size.height - 0.5f),
                Offset(size.width, size.height - 0.5f), 1f)
        }
    }

// ---------------------------------------------------------------- bars and tables

/** A destination in the navigation bar. */
internal data class Ios6TabItem(val label: String, val icon: ImageVector)

/** Bottom navigation with an indicator on the active destination. */
@Composable
internal fun Ios6TabBar(items: List<Ios6TabItem>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier,
                        tags: Map<Int, String> = emptyMap()) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().background(colors.surface)) {
        Ios6Separator()
        Row(Modifier.fillMaxWidth().height(58.dp)) {
            items.forEachIndexed { index, item ->
                val active = index == selected
                val ink = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant
                Column(Modifier.weight(1f).fillMaxHeight()
                    .selectable(active, role = Role.Tab) { onSelect(index) }
                    .then(tags[index]?.let { Modifier.testTag(it) } ?: Modifier)
                    .semantics { contentDescription = item.label },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Box(Modifier.size(52.dp, 26.dp).background(
                        if (active) colors.primaryContainer else Color.Transparent, CircleShape),
                        contentAlignment = Alignment.Center) {
                        Icon(item.icon, null, Modifier.size(20.dp), tint = ink)
                    }
                    Text(item.label, style = MaterialTheme.typography.labelSmall, color = ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- controls

/** A compact choice between adjacent options. */
@Composable
internal fun Ios6Segmented(labels: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier,
                           compact: Boolean = false, tags: Map<Int, String> = emptyMap()) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().height(36.dp)
        .background(colors.surfaceVariant, RoundedCornerShape(12.dp)).padding(3.dp)) {
        labels.forEachIndexed { index, label ->
            val isSelected = index == selectedIndex
            Box(Modifier.weight(1f).fillMaxHeight()
                .then(if (isSelected) Modifier.background(colors.primaryContainer, RoundedCornerShape(9.dp)) else Modifier)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onSelect(index) }
                .then(tags[index]?.let { Modifier.testTag(it) } ?: Modifier)
                .padding(horizontal = 2.dp), contentAlignment = Alignment.Center) {
                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                    style = (if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium)
                        .copy(color = if (isSelected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                            fontWeight = FontWeight.Bold))
            }
        }
    }
}

/** App switch with the platform control semantics. */
@Composable
internal fun Ios6Switch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier,
                        enabled: Boolean = true, tag: String? = null) {
    androidx.compose.material3.Switch(checked = checked, onCheckedChange = onCheckedChange,
        modifier = modifier.then(if (tag != null) Modifier.testTag(tag) else Modifier), enabled = enabled)
}

/**
 * The blue tick iOS 6 puts beside the picked row. It is a mark, not a little control: no bezel,
 * no gloss, no circle. A glossy radio button is the Android vocabulary, and on this interface
 * it is the first thing that reads as a theme rather than as the system.
 */
@Composable
internal fun Ios6Radio(selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true, tag: String? = null) {
    val tint = if (enabled) Ios6.Blue else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    Box(modifier.size(28.dp).selectable(selected = selected, interactionSource = remember { MutableInteractionSource() }, indication = null,
        enabled = enabled && onClick != null, role = Role.RadioButton) { onClick?.invoke() }.then(if (tag != null) Modifier.testTag(tag) else Modifier),
        contentAlignment = Alignment.Center) {
        if (selected) {
            Canvas(Modifier.size(17.dp)) {
                val stroke = 2.4.dp.toPx()
                drawLine(tint, Offset(size.width * 0.08f, size.height * 0.52f),
                    Offset(size.width * 0.38f, size.height * 0.82f), stroke, cap = StrokeCap.Round)
                drawLine(tint, Offset(size.width * 0.38f, size.height * 0.82f),
                    Offset(size.width * 0.94f, size.height * 0.18f), stroke, cap = StrokeCap.Round)
            }
        }
    }
}

/**
 * The iOS 6 slider: a recessed track, a blue fill with a bright top edge, and a chrome thumb.
 * Drawn in one canvas so the thumb can travel the full width, with drag and tap on top.
 */
@Composable
internal fun Ios6Slider(value: Float, onValueChange: (Float) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                        valueRange: ClosedFloatingPointRange<Float> = 0f..1f, onValueChangeFinished: (() -> Unit)? = null) {
    androidx.compose.material3.Slider(value = value, onValueChange = onValueChange,
        modifier = modifier, enabled = enabled, valueRange = valueRange,
        onValueChangeFinished = onValueChangeFinished)
}

@Composable
internal fun Ios6ProgressBar(progress: Float?, modifier: Modifier = Modifier, height: Dp = 10.dp) {
    val track = modifier.fillMaxWidth().height(height).clip(CircleShape)
    if (progress == null) {
        androidx.compose.material3.LinearProgressIndicator(modifier = track)
    } else {
        androidx.compose.material3.LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = track)
    }
}

/** The twelve-spoke iOS spinner: each spoke a little brighter than the one behind it. */
@Composable
internal fun Ios6Spinner(modifier: Modifier = Modifier, color: Color = Color.White, spokes: Int = 12) {
    val transition = rememberInfiniteTransition(label = "spinner")
    val turn by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "turn")
    Canvas(modifier) {
        val radius = size.minDimension / 2f
        val inner = radius * 0.30f
        val outer = radius * 0.92f
        for (i in 0 until spokes) {
            val angle = ((i.toFloat() / spokes) * 360f + turn) * PI.toFloat() / 180f
            val alpha = (0.14f + 0.86f * (i.toFloat() / spokes)).coerceAtMost(1f)
            drawLine(color.copy(alpha = alpha),
                Offset(center.x + inner * cos(angle), center.y + inner * sin(angle)),
                Offset(center.x + outer * cos(angle), center.y + outer * sin(angle)),
                strokeWidth = radius * 0.19f, cap = StrokeCap.Round)
        }
    }
}

/** The grey chevron that ends a tappable iOS table row. */
@Composable
internal fun Ios6Chevron(dark: Boolean = Ios6.isDark(), modifier: Modifier = Modifier) {
    Canvas(modifier.size(10.dp, 16.dp)) {
        val colour = if (dark) Color(0xFF5A5A60) else Color(0xFF9A9AA0)
        drawLine(colour, Offset(size.width * 0.2f, size.height * 0.08f), Offset(size.width * 0.78f, size.height * 0.5f), 2.2f, cap = StrokeCap.Round)
        drawLine(colour, Offset(size.width * 0.78f, size.height * 0.5f), Offset(size.width * 0.2f, size.height * 0.92f), 2.2f, cap = StrokeCap.Round)
    }
}

// ---------------------------------------------------------------- fields

/** A label in the small bold grey iOS puts above a field. */
@Composable
internal fun Ios6FieldLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(start = 2.dp, bottom = 4.dp),
        style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold))
}

/**
 * A text field as iOS 6 draws one: a white inset box with a hairline border and a soft inner
 * shade, the text in Helvetica's size, and the placeholder in grey.
 */
@Composable
internal fun Ios6TextFieldCore(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    minLines: Int = 1,
    textStyle: TextStyle = LocalTextStyle.current,
) {
    val dark = Ios6.isDark()
    val shape = RoundedCornerShape(6.dp)
    Row(modifier.fillMaxWidth().ios6Lacquer(shape,
        if (dark) Color(0xFF121214) else Color(0xFFFFFFFF),
        if (dark) Color(0xFF0B0B0C) else Color(0xFFF4F4F7),
        if (dark) Color(0xFF3A3A3E) else Color(0xFFA6A6AB), gloss = 0f)
        .padding(horizontal = 10.dp, vertical = 8.dp).alpha(if (enabled) 1f else 0.55f),
        verticalAlignment = Alignment.Top) {
        leadingIcon?.let { Box(Modifier.padding(end = 8.dp, top = 2.dp), contentAlignment = Alignment.Center) { it() } }
        Box(Modifier.weight(1f)) {
            if (value.text.isEmpty() && placeholder != null) {
                Box(Modifier.padding(top = 1.dp)) {
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) { placeholder() }
                }
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth(),
                enabled = enabled,
                textStyle = textStyle.copy(color = MaterialTheme.colorScheme.onSurface),
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                singleLine = singleLine,
                minLines = minLines,
                cursorBrush = SolidColor(Ios6.Blue))
        }
        trailingIcon?.let { Box(Modifier.padding(start = 8.dp, top = 2.dp), contentAlignment = Alignment.Center) { it() } }
    }
}

/** The same inset field, holding a plain String (Compose keeps the caret for us). */
@Composable
internal fun Ios6TextFieldCore(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    minLines: Int = 1,
    textStyle: TextStyle = LocalTextStyle.current,
) {
    val dark = Ios6.isDark()
    val shape = RoundedCornerShape(6.dp)
    Row(modifier.fillMaxWidth().ios6Lacquer(shape,
        if (dark) Color(0xFF121214) else Color(0xFFFFFFFF),
        if (dark) Color(0xFF0B0B0C) else Color(0xFFF4F4F7),
        if (dark) Color(0xFF3A3A3E) else Color(0xFFA6A6AB), gloss = 0f)
        .padding(horizontal = 10.dp, vertical = 8.dp).alpha(if (enabled) 1f else 0.55f),
        verticalAlignment = Alignment.Top) {
        leadingIcon?.let { Box(Modifier.padding(end = 8.dp, top = 2.dp), contentAlignment = Alignment.Center) { it() } }
        Box(Modifier.weight(1f)) {
            if (value.isEmpty() && placeholder != null) {
                Box(Modifier.padding(top = 1.dp)) {
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) { placeholder() }
                }
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth(),
                enabled = enabled,
                textStyle = textStyle.copy(color = MaterialTheme.colorScheme.onSurface),
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                singleLine = singleLine,
                minLines = minLines,
                cursorBrush = SolidColor(Ios6.Blue))
        }
        trailingIcon?.let { Box(Modifier.padding(start = 8.dp, top = 2.dp), contentAlignment = Alignment.Center) { it() } }
    }
}

/** The store's search field, which takes the title's place in the bar. */
@Composable
internal fun Ios6SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Search",
    onSearch: (() -> Unit)? = null,
) {
    val dark = Ios6.isDark()
    val shape = RoundedCornerShape(6.dp)
    Row(modifier.heightIn(min = 34.dp).ios6Lacquer(shape,
        if (dark) Color(0xFF121214) else Color(0xFFFFFFFF),
        if (dark) Color(0xFF0B0B0C) else Color(0xFFF4F4F7),
        if (dark) Color(0xFF3A3A3E) else Color(0xFFA6A6AB), gloss = 0f)
        .padding(horizontal = 9.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Search, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(6.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant))
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch?.invoke() }),
                singleLine = true,
                cursorBrush = SolidColor(Ios6.Blue))
        }
        if (value.isNotEmpty()) Icon(Icons.Filled.Clear, "Clear", Modifier.size(16.dp).clickable { onValueChange("") },
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
