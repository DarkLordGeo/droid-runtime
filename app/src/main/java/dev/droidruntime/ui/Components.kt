package dev.droidruntime.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.toClipEntry
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.droidruntime.LogView
import dev.droidruntime.Task
import dev.droidruntime.TaskState

val CardShape = RoundedCornerShape(22.dp)

@Composable
fun GlassCard(modifier: Modifier = Modifier, accent: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    val bg = MaterialTheme.colorScheme.surfaceContainer
    Column(
        modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(
                Brush.linearGradient(
                    listOf((accent ?: Color.White).copy(alpha = if (accent != null) 0.10f else 0.035f), bg.copy(alpha = 0.92f))
                )
            )
            .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.12f), Color.White.copy(alpha = 0.03f))), CardShape)
            .padding(18.dp),
        content = content,
    )
}

@Composable
fun ScreenScaffold(title: String, subtitle: String, actions: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            actions()
        }
        content()
    }
}

enum class Tone { Good, Warn, Bad, Neutral, Info }

fun Tone.color() = when (this) {
    Tone.Good -> Palette.Good; Tone.Warn -> Palette.Warn; Tone.Bad -> Palette.Bad
    Tone.Neutral -> Palette.Muted; Tone.Info -> Palette.Primary
}

@Composable
fun StatusPill(text: String, tone: Tone, pulse: Boolean = false) {
    val c by animateColorAsState(tone.color(), label = "pill")
    val alpha = if (pulse) {
        val t = rememberInfiniteTransition(label = "pulse")
        t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a").value
    } else 1f
    Row(
        Modifier.clip(CircleShape).background(c.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(c.copy(alpha = alpha)))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = c, maxLines = 1)
    }
}

@Composable
fun SectionLabel(text: String) = Text(
    text.uppercase(), style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, start = 4.dp),
)

@Composable
fun IconBadge(icon: ImageVector, tint: Color = MaterialTheme.colorScheme.primary) {
    Box(
        Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(tint.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp)) }
}

@Composable
fun Metric(label: String, value: String, modifier: Modifier = Modifier, sub: String? = null, progress: Float? = null, tone: Tone = Tone.Info) {
    GlassCard(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (progress != null) {
            Spacer(Modifier.height(8.dp))
            val p by animateFloatAsState(progress.coerceIn(0f, 1f), label = "m")
            LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                color = tone.color(), trackColor = Color.White.copy(alpha = 0.06f), drawStopIndicator = {})
        }
        if (sub != null) {
            Spacer(Modifier.height(6.dp))
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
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
fun Notice(text: String, tone: Tone = Tone.Info, icon: ImageVector = Icons.Outlined.Info) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(tone.color().copy(alpha = 0.09f))
            .border(1.dp, tone.color().copy(alpha = 0.18f), RoundedCornerShape(16.dp)).padding(12.dp),
    ) {
        Icon(icon, null, tint = tone.color(), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String) {
    GlassCard {
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(36.dp))
            Spacer(Modifier.height(10.dp))
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun SmallAction(text: String, icon: ImageVector? = null, enabled: Boolean = true, tonal: Boolean = false, onClick: () -> Unit) {
    val pad = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
    val inner: @Composable RowScope.() -> Unit = {
        if (icon != null) { Icon(icon, null, Modifier.size(17.dp)); Spacer(Modifier.width(6.dp)) }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
    if (tonal) FilledTonalButton(onClick, enabled = enabled, contentPadding = pad, content = inner)
    else Button(onClick, enabled = enabled, contentPadding = pad, content = inner)
}

@Composable
fun TaskCard(task: Task, onLog: () -> Unit, onDismiss: () -> Unit) {
    val tone = when (task.state) { TaskState.Running -> Tone.Info; TaskState.Success -> Tone.Good; TaskState.Failed -> Tone.Bad }
    GlassCard(accent = tone.color()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(task.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            StatusPill(task.state.name, tone, pulse = task.state == TaskState.Running)
        }
        Spacer(Modifier.height(8.dp))
        if (task.state == TaskState.Running) {
            if (task.steps > 0) {
                val p by animateFloatAsState(task.step.toFloat() / task.steps, label = "t")
                LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth().clip(CircleShape), drawStopIndicator = {})
            } else LinearProgressIndicator(Modifier.fillMaxWidth().clip(CircleShape))
            Spacer(Modifier.height(8.dp))
        }
        Text(
            (if (task.steps > 0 && task.state == TaskState.Running) "Step ${task.step}/${task.steps} · " else "") + task.detail,
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AnimatedVisibility(task.log.isNotBlank()) {
            Text(
                task.log.trimEnd().lines().takeLast(4).joinToString("\n"), style = Mono,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 4, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.3f)).padding(8.dp),
            )
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
            if (task.log.isNotBlank()) TextButton(onLog) { Text("Full log") }
            if (task.state != TaskState.Running) TextButton(onDismiss) { Text("Dismiss") }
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
                    IconButton({ scope.launch { clip.setClipEntry(android.content.ClipData.newPlainText("DroidRuntime", view.text).toClipEntry()) } }) { Icon(Icons.Outlined.ContentCopy, "Copy") }
                    IconButton(onClose) { Icon(Icons.Outlined.Close, "Close") }
                }
                Box(
                    Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.45f)).padding(10.dp)
                ) {
                    if (view.loading) CircularProgressIndicator(Modifier.align(Alignment.Center))
                    else {
                        val v = rememberScrollState()
                        LaunchedEffect(view.text) { v.scrollTo(v.maxValue) }
                        SelectionContainer {
                            Text(view.text, style = Mono, modifier = Modifier.verticalScroll(v).horizontalScroll(rememberScrollState()))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(body) },
    confirmButton = { TextButton({ onConfirm(); onDismiss() }) { Text(confirm, color = Palette.Bad) } },
    dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
)

fun formatKb(kb: Long): String = formatBytes(kb * 1024)
fun formatBytes(b: Long): String = when {
    b >= 1L shl 30 -> "%.1f GB".format(b / 1073741824.0)
    b >= 1L shl 20 -> "%.0f MB".format(b / 1048576.0)
    b >= 1024 -> "%.0f KB".format(b / 1024.0)
    else -> "$b B"
}

@Composable
fun SelectionContainer(content: @Composable () -> Unit) = androidx.compose.foundation.text.selection.SelectionContainer(content = content)
