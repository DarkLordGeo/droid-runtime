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
