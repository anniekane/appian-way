package com.annie.appianway.ui.sync

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.annie.appianway.protocol.MapRole
import com.annie.appianway.sync.Connection
import com.annie.appianway.sync.ServerSync
import com.annie.appianway.sync.SyncLink
import com.annie.appianway.sync.SyncMode
import com.annie.appianway.ui.icons.AppIcons

class SyncStatus(val kind: Kind, val text: String) {
    enum class Kind {
        InStep,
        Working,
        Waiting,
        Problem,
    }
}

fun syncStatus(link: SyncLink, busy: Boolean, problem: String?, connection: Connection): SyncStatus {
    val serverAway = connection == Connection.Unreachable || connection == Connection.Connecting
    val automatic = link.mode == SyncMode.Auto
    return when {
        busy -> SyncStatus(SyncStatus.Kind.Working, "Syncing…")
        connection == Connection.Paused -> SyncStatus(SyncStatus.Kind.Waiting, "Not syncing - offline mode")
        problem != null -> SyncStatus(SyncStatus.Kind.Problem, problem)
        link.dirty && !link.role.canEdit -> SyncStatus(SyncStatus.Kind.Waiting, "Changes here are not synced to the server: view only")
        link.unsent -> when {
            !automatic -> SyncStatus(SyncStatus.Kind.Waiting, "Not on the server yet")
            serverAway -> waitingForServer()
            else -> SyncStatus(SyncStatus.Kind.Working, "Sending…")
        }
        link.dirty && link.behind -> when {
            !automatic -> SyncStatus(SyncStatus.Kind.Waiting, "Changes here and on the server")
            serverAway -> waitingForServer()
            else -> SyncStatus(SyncStatus.Kind.Working, "Syncing…")
        }
        link.dirty -> when {
            !automatic -> SyncStatus(SyncStatus.Kind.Waiting, "Changes not yet on the server")
            serverAway -> waitingForServer()
            else -> SyncStatus(SyncStatus.Kind.Working, "Sending…")
        }
        link.behind -> when {
            !automatic -> SyncStatus(SyncStatus.Kind.Waiting, "Newer version on the server")
            serverAway -> waitingForServer()
            else -> SyncStatus(SyncStatus.Kind.Working, "Fetching…")
        }
        else -> SyncStatus(SyncStatus.Kind.InStep, if (link.role == MapRole.Viewer) "Synced: view only" else "Synced")
    }
}

private fun waitingForServer() = SyncStatus(SyncStatus.Kind.Waiting, "Waiting for the server")

fun sharingSummary(link: SyncLink): String? = when {
    link.role != MapRole.Owner -> "Shared by ${link.owner?.displayName?.takeIf { it.isNotBlank() } ?: "someone else"}"
    link.sharedWith == 1 -> "Shared with 1 person"
    link.sharedWith > 1 -> "Shared with ${link.sharedWith} people"
    else -> null
}

internal val SyncStatus.Kind.icon: ImageVector
    get() = when (this) {
        SyncStatus.Kind.InStep -> AppIcons.CloudDone
        SyncStatus.Kind.Working -> AppIcons.Sync
        SyncStatus.Kind.Waiting -> AppIcons.CloudUpload
        SyncStatus.Kind.Problem -> AppIcons.SyncProblem
    }

@Composable
fun SyncStatusLine(
    sync: ServerSync,
    mapId: String,
    modifier: Modifier = Modifier,
    withSharing: Boolean = false,
    style: TextStyle = MaterialTheme.typography.labelMedium,
) {
    val link = sync.links[mapId]
    if (link == null) {
        if (sync.syncsAfterSignIn(mapId)) {
            StatusLine(AppIcons.CloudOff, "Not syncing: signed out", MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, style, modifier)
        }
        return
    }
    val status = syncStatus(link, sync.isBusy(mapId), sync.problemOf(mapId), sync.connection)
    val color: Color = when (status.kind) {
        SyncStatus.Kind.Problem -> MaterialTheme.colorScheme.error
        SyncStatus.Kind.InStep -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val sharing = if (withSharing) sharingSummary(link) else null
    StatusLine(
        icon = status.kind.icon,
        text = if (sharing == null) status.text else "${status.text} - $sharing",
        color = color,
        maxLines = if (status.kind == SyncStatus.Kind.Problem) 3 else 1,
        style = style,
        modifier = modifier,
    )
}

@Composable
private fun StatusLine(icon: ImageVector, text: String, color: Color, maxLines: Int, style: TextStyle, modifier: Modifier) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = style, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}
