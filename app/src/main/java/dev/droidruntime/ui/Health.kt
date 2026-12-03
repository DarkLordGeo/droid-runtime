package dev.droidruntime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.droidruntime.Label
import dev.droidruntime.Tone
import dev.droidruntime.engine.BridgeStatus
import dev.droidruntime.relativeTime

/** Overall verdict shown to the user, combining "is it loaded" with what the extension reports. */
data class Verdict(val label: String, val tone: Tone, val icon: ImageVector)

fun verdict(status: BridgeStatus?, error: String?): Verdict = when {
    error != null -> Verdict("Not working", Tone.Bad, Icons.Outlined.Cancel)
    status == null -> Verdict("Not checked yet", Tone.Neutral, Icons.Outlined.HelpOutline)
    status.health == "ok" -> Verdict("Working", Tone.Good, Icons.Outlined.CheckCircle)
    status.health == "warning" -> Verdict("Needs attention", Tone.Warn, Icons.Outlined.WarningAmber)
    status.health == "error" -> Verdict("Problem", Tone.Bad, Icons.Outlined.ErrorOutline)
    else -> Verdict("Paused", Tone.Neutral, Icons.Outlined.PauseCircle)
}

/** Library verdict: the extension's own status if it reports one, else the last load check. */
fun libraryVerdict(status: BridgeStatus?, check: dev.droidruntime.data.ExtensionCheck?): Pair<Verdict, String>? = when {
    status != null -> verdict(status, null).let { v -> v to (if (status.headline.equals(v.label, true)) status.detail ?: status.headline else status.headline) }
    check == null -> null
    check.passed -> Verdict("Working", Tone.Good, Icons.Outlined.CheckCircle) to "Loaded and running in ${check.profile}"
    else -> Verdict("Not working", Tone.Bad, Icons.Outlined.Cancel) to check.summary
}

@Composable
fun OfflineBanner() {
    Row(
        Modifier.fillMaxWidth().background(Tone.Warn.color().copy(alpha = 0.16f)).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.WifiOff, null, tint = Tone.Warn.color(), modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text("No internet connection. Installs, sign-ins and web pages will wait until you're back online.",
            style = MaterialTheme.typography.bodySmall)
    }
}

/** Big at-a-glance status of an extension plus its recent completed work. */
@Composable
fun ExtensionHealthCard(
    status: BridgeStatus?, error: String?, loading: Boolean, online: Boolean, now: Long,
    onRefresh: () -> Unit, onAction: (String) -> Unit, actionBusy: Boolean,
) {
    val v = verdict(status, error)
    val c = v.tone.color()
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(c.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
                Icon(v.icon, null, tint = c, modifier = Modifier.size(30.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(v.label, style = MaterialTheme.typography.titleLarge, color = c)
                val line = error ?: status?.let { if (it.headline.equals(v.label, true)) it.detail else it.headline } ?: "Checking…"
                if (line != null) Text(line, style = MaterialTheme.typography.bodyMedium)
            }
            IconButton(onRefresh, enabled = !loading) { Icon(Icons.Outlined.Refresh, "Refresh status") }
        }
        if (loading) { Spacer(Modifier.height(8.dp)); LinearProgressIndicator(Modifier.fillMaxWidth()) }
        status?.detail?.takeUnless { status.headline.equals(v.label, true) }?.let { Spacer(Modifier.height(6.dp)); Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (status?.needsNetwork == true && !online) {
            Spacer(Modifier.height(8.dp))
            Notice("You're offline, so it can't reach the internet right now. It continues when you reconnect.", Tone.Warn, Icons.Outlined.WifiOff)
        }
        status?.updatedAt?.takeIf { it > 0 }?.let {
            Text("Updated ${relativeTime(it, now)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp))
        }
        if (!status?.actions.isNullOrEmpty()) {
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                status!!.actions.forEach { a ->
                    if (a.primary) PrimaryButton(a.label, enabled = !actionBusy) { onAction(a.id) }
                    else SecondaryButton(a.label, enabled = !actionBusy) { onAction(a.id) }
                }
            }
        }
    }
    if (status != null) {
        SectionHeader("Recent work")
        AppCard {
            if (status.activity.isEmpty()) Text("Nothing done yet.", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            val ok = status.activity.count { it.result == "ok" }
            val fail = status.activity.count { it.result == "fail" }
            if (status.activity.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                StatusPill(Label("$ok succeeded", Tone.Good))
                StatusPill(Label("$fail failed", if (fail > 0) Tone.Bad else Tone.Neutral))
            }
            var all by remember { mutableStateOf(false) }
            (if (all) status.activity else status.activity.take(6)).forEach { a ->
                val (icon, tone) = when (a.result) {
                    "ok" -> Icons.Outlined.CheckCircle to Tone.Good
                    "fail" -> Icons.Outlined.Cancel to Tone.Bad
                    else -> Icons.Outlined.Info to Tone.Info
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
                    Icon(icon, a.result, tint = tone.color(), modifier = Modifier.size(18.dp).padding(top = 1.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(a.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(8.dp))
                    Text(relativeTime(a.ts, now), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (status.activity.size > 6) TextButton({ all = !all }) { Text(if (all) "Show less" else "Show all ${status.activity.size}") }
        }
    }
}
