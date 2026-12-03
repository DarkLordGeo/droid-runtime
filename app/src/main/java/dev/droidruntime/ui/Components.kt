package dev.droidruntime.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.droidruntime.Label
import dev.droidruntime.LogView
import dev.droidruntime.Problem
import dev.droidruntime.Task
import dev.droidruntime.TaskState
import dev.droidruntime.Tone
import kotlinx.coroutines.launch

val CardShape = RoundedCornerShape(16.dp)

@Composable
fun Tone.color(): Color = LocalStatusColors.current.let {
    when (this) { Tone.Good -> it.good; Tone.Warn -> it.warn; Tone.Bad -> it.bad; Tone.Info -> it.info; Tone.Neutral -> it.neutral }
}

/** Flat surface card; the only container style used across screens. */
@Composable
fun AppCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    if (onClick != null) Card(onClick, modifier.fillMaxWidth().animateContentSize(), shape = CardShape, colors = colors, border = border) {
        Column(Modifier.padding(16.dp), content = content)
    } else Card(modifier.fillMaxWidth().animateContentSize(), shape = CardShape, colors = colors, border = border) {
        Column(Modifier.padding(16.dp), content = content)
    }
}

@Composable
fun ScreenScaffold(
    title: String, subtitle: String? = null, onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 56.dp)) {
            if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            actions()
        }
        content()
    }
}

@Composable
fun SectionHeader(text: String, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@Composable
fun StatusPill(label: Label, pulse: Boolean = false) {
    val c = label.tone.color()
    val alpha = if (pulse) {
        rememberInfiniteTransition(label = "pulse").animateFloat(0.35f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "a").value
    } else 1f
    Row(
        Modifier.clip(CircleShape).background(c.copy(alpha = 0.13f)).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(c.copy(alpha = alpha)))
        Spacer(Modifier.width(6.dp))
        Text(label.text, style = MaterialTheme.typography.labelMedium, color = c, maxLines = 1)
    }
}

@Composable
fun IconBadge(icon: ImageVector, tint: Color = MaterialTheme.colorScheme.primary) {
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(tint.copy(alpha = 0.13f)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
    }
}

/** Title/subtitle row with optional leading icon and trailing content, at least 56dp tall. */
@Composable
fun InfoRow(icon: ImageVector?, title: String, subtitle: String? = null, tint: Color? = null, onClick: (() -> Unit)? = null,
            logo: String? = null, trailing: @Composable (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(10.dp))
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (logo != null) { BrandLogo(logo); Spacer(Modifier.width(12.dp)) }
        else if (icon != null) { IconBadge(icon, tint ?: MaterialTheme.colorScheme.primary); Spacer(Modifier.width(12.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing?.let { Spacer(Modifier.width(8.dp)); it() }
    }
}

@Composable
fun KeyValue(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(k, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(120.dp))
        Text(v, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
    }
}

@Composable
fun Notice(text: String, tone: Tone = Tone.Info, icon: ImageVector = Icons.Outlined.Info, action: (@Composable () -> Unit)? = null) {
    val c = tone.color()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.copy(alpha = 0.09f)).padding(12.dp)) {
        Row {
            Icon(icon, null, tint = c, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        }
        if (action != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { action() }
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, action: (@Composable () -> Unit)? = null) {
    AppCard {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(36.dp))
            Spacer(Modifier.height(8.dp))
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (action != null) { Spacer(Modifier.height(12.dp)); action() }
        }
    }
}

/** Collapsible section for technical details. */
@Composable
fun Expandable(title: String, initiallyOpen: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable { mutableStateOf(initiallyOpen) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { open = !open },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (open) "Collapse" else "Expand",
                tint = MaterialTheme.colorScheme.primary)
        }
        AnimatedVisibility(open) { Column(content = content) }
    }
}

@Composable
fun LogText(text: String, maxLines: Int = Int.MAX_VALUE) {
    Text(
        text.trimEnd(), style = Mono, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(10.dp),
    )
}

// Icon stays second so call sites read naturally: PrimaryButton("Open", Icons.X) { … }
@Suppress("ModifierParameter")
@Composable
fun PrimaryButton(text: String, icon: ImageVector? = null, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(onClick, modifier.heightIn(min = 48.dp), enabled = enabled) {
        if (icon != null) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text)
    }
}

// Icon stays second so call sites read naturally: SecondaryButton("Open", Icons.X) { … }
@Suppress("ModifierParameter")
@Composable
fun SecondaryButton(text: String, icon: ImageVector? = null, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(onClick, modifier.heightIn(min = 48.dp), enabled = enabled) {
        if (icon != null) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text)
    }
}

/** Progress of a long operation: current step, a progress bar, the last log lines, and the outcome. */
@Composable
fun TaskProgress(task: Task, onLog: () -> Unit, onDismiss: (() -> Unit)? = null) {
    val label = when (task.state) {
        TaskState.Running -> Label("In progress", Tone.Info)
        TaskState.Success -> Label("Done", Tone.Good)
        TaskState.Failed -> Label("Failed", Tone.Bad)
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(task.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            StatusPill(label, pulse = task.state == TaskState.Running)
        }
        Spacer(Modifier.height(8.dp))
        if (task.state == TaskState.Running) {
            if (task.steps > 0) {
                val p by animateFloatAsState(task.step.toFloat() / task.steps, label = "p")
                LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth().clip(CircleShape), drawStopIndicator = {})
            } else LinearProgressIndicator(Modifier.fillMaxWidth().clip(CircleShape))
            Spacer(Modifier.height(8.dp))
        }
        Text(
            (if (task.steps > 0 && task.state == TaskState.Running) "Step ${task.step} of ${task.steps}: " else "") + task.detail,
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (task.log.isNotBlank()) TextButton(onLog) { Text("View log") }
            if (onDismiss != null && task.state != TaskState.Running) TextButton(onDismiss) { Text("Dismiss") }
        }
    }
}

@Composable
fun LogDialog(view: LogView, onClose: () -> Unit) {
    val clip = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.85f), shape = CardShape, color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(view.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    IconButton({ scope.launch { clip.setClipEntry(android.content.ClipData.newPlainText("log", view.text).toClipEntry()) } }) {
                        Icon(Icons.Outlined.ContentCopy, "Copy log")
                    }
                    IconButton(onClose) { Icon(Icons.Outlined.Close, "Close") }
                }
                Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(10.dp)) {
                    if (view.loading) CircularProgressIndicator(Modifier.align(Alignment.Center))
                    else {
                        val v = rememberScrollState()
                        LaunchedEffect(view.text) { v.scrollTo(v.maxValue) }
                        androidx.compose.foundation.text.selection.SelectionContainer {
                            Text(view.text, style = Mono, modifier = Modifier.verticalScroll(v).horizontalScroll(rememberScrollState()))
                        }
                    }
                }
            }
        }
    }
}

/** A failure in plain language, with the raw output behind "Technical details". */
@Composable
fun ProblemDialog(p: Problem, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    icon = { Icon(Icons.Outlined.ErrorOutline, null, tint = Tone.Bad.color()) },
    title = { Text(p.title) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(p.message)
            if (p.details.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Expandable("Technical details") { LogText(p.details) }
            }
        }
    },
    confirmButton = { TextButton(onClose) { Text("OK") } },
)

@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(body) },
    confirmButton = { TextButton({ onConfirm(); onDismiss() }) { Text(confirm, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold) } },
    dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
)

fun formatKb(kb: Long): String = formatBytes(kb * 1024)
fun formatBytes(b: Long): String = when {
    b >= 1L shl 30 -> "%.1f GB".format(b / 1073741824.0)
    b >= 1L shl 20 -> "%.0f MB".format(b / 1048576.0)
    b >= 1024 -> "%.0f KB".format(b / 1024.0)
    else -> "$b B"
}
