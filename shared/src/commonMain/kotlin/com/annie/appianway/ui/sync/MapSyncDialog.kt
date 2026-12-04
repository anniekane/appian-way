package com.annie.appianway.ui.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.annie.appianway.AppGraph
import com.annie.appianway.protocol.MapEntry
import com.annie.appianway.protocol.MapRole
import com.annie.appianway.protocol.ShareSpec
import com.annie.appianway.protocol.UserInfo
import com.annie.appianway.sync.Answer
import com.annie.appianway.sync.Connection
import com.annie.appianway.sync.ServerSync
import com.annie.appianway.sync.SyncLink
import com.annie.appianway.sync.SyncMode
import com.annie.appianway.sync.SyncOutcome
import com.annie.appianway.ui.common.GroupTitle
import com.annie.appianway.ui.common.Option
import com.annie.appianway.ui.icons.AppIcons
import kotlinx.coroutines.launch

// is map synced and how is it synced, who its shared with
@Composable
fun MapSyncDialog(graph: AppGraph, mapId: String, mapName: String, onOpenServer: () -> Unit, onDismiss: () -> Unit) {
    val sync = graph.sync
    val scope = rememberCoroutineScope()
    val account = sync.account
    val link = sync.links[mapId]
    val paused = sync.connection == Connection.Paused
    var sharing by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sync & sharing") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("“$mapName”", style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                if (account == null) {
                    Text(
                        when {
                            sync.connection == Connection.SessionEnded -> "You have been signed out of your server. Sign in again to sync this map."
                            sync.syncsAfterSignIn(mapId) -> "You are signed out, so this map is not being synced."
                            else -> "This map is on this device only. Sign in to your server to sync it there " +
                                "and to share it with the other people on the server."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    if (paused) {
                        Note(AppIcons.CloudOff, "Offline mode is on; nothing is synced. It may be switched off in Settings.")
                        Spacer(Modifier.height(8.dp))
                    }
                    GroupTitle("On ${account.serverName}")
                    val lookingOnly = link != null && !link.role.canEdit
                    Option(
                        title = "Not synced",
                        subtitle = if (link == null) "Only on this device" else "Stop syncing: the map remains here and on the server, separately",
                        selected = link == null,
                        onSelect = { sync.stopSyncing(mapId) },
                    )
                    Option(
                        title = "Manual",
                        subtitle = if (lookingOnly) "Changes are fetched when you press Sync" else "Changes are sent and fetched when you press Sync",
                        selected = link?.mode == SyncMode.Manual,
                        enabled = link != null || !paused,
                        onSelect = { choose(sync, mapId, link, SyncMode.Manual) },
                    )
                    Option(
                        title = "Automatic",
                        subtitle = if (lookingOnly) "Changes arrive as they are made" else "Changes are sent as you make them",
                        selected = link?.mode == SyncMode.Auto,
                        enabled = link != null || !paused,
                        onSelect = { choose(sync, mapId, link, SyncMode.Auto) },
                    )
                    if (link != null) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FilledTonalButton(
                                onClick = {
                                    outcome = null
                                    scope.launch { outcome = said(sync.syncNow(mapId)) }
                                },
                                enabled = !paused && !sync.isBusy(mapId),
                            ) {
                                Icon(AppIcons.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Sync now")
                            }
                            Spacer(Modifier.width(12.dp))
                            SyncStatusLine(sync, mapId, Modifier.weight(1f))
                        }
                        outcome?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                        }
                        Spacer(Modifier.height(12.dp))
                        GroupTitle("Sharing")
                        Sharing(link, paused, onShare = { sharing = true })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        dismissButton = if (account == null) {
            { TextButton(onClick = { onDismiss(); onOpenServer() }) { Text("Sign in…") } }
        } else {
            null
        },
    )

    if (sharing) ShareDialog(graph, mapId, mapName, onDismiss = { sharing = false })
}

private fun choose(sync: ServerSync, mapId: String, link: SyncLink?, mode: SyncMode) {
    if (link == null) sync.startSyncing(mapId, mode) else sync.setMode(mapId, mode)
}

internal fun said(outcome: SyncOutcome): String = when (outcome) {
    SyncOutcome.UpToDate -> "Nothing to sync: this device and the server have the same version."
    is SyncOutcome.Done -> when {
        outcome.sent && outcome.received -> "Synced: your changes were sent, and changes from the server were merged."
        outcome.sent -> "Synced: your changes were sent."
        else -> "Synced: changes from the server were fetched."
    }
    is SyncOutcome.Failed -> outcome.reason
}

@Composable
private fun Sharing(link: SyncLink, paused: Boolean, onShare: () -> Unit) {
    if (link.role == MapRole.Owner) {
        Text(
            when {
                link.unsent -> "Once the map is synced to the server, you can share it with other people there."
                else -> sharingSummary(link)?.let { "$it. Share recipients are view-only: they may see the map, and every future change made." }
                    ?: "Not shared: other users on this server can't see this map. The server's admin can still see it."
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        TextButton(onClick = onShare, enabled = !link.unsent && !paused) {
            Icon(AppIcons.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Choose who to share with")
        }
    } else {
        val owner = link.owner?.displayName?.takeIf { it.isNotBlank() } ?: "Someone else on the server"
        Text(
            "$owner shared this map with you to look at. You see every change they make to it, but cannot make changes.",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
internal fun Note(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, modifier: Modifier = Modifier, error: Boolean = false) {
    val color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.Top, modifier = modifier) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.padding(top = 1.dp).size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = color)
    }
}

// -------shared with-----------------------------------------

@Composable
fun ShareDialog(graph: AppGraph, mapId: String, mapName: String, onDismiss: () -> Unit) {
    val sync = graph.sync
    val scope = rememberCoroutineScope()
    val me = sync.account?.user?.id
    var people by remember { mutableStateOf<List<UserInfo>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val chosen = remember { mutableStateListOf<String>() }

    LaunchedEffect(Unit) {
        val everyone = sync.ask { it.users() }
        val maps = sync.ask { it.maps() }
        when {
            everyone is Answer.Failed -> problem = everyone.reason
            maps is Answer.Failed -> problem = maps.reason
            else -> {
                val entry = (maps as Answer.Ok).value.maps.firstOrNull { it.id == mapId }
                if (entry == null) {
                    problem = "This map is not on the server (any more)."
                } else {
                    chosen.addAll(entry.shares.map { it.user.id }.distinct())
                    people = (everyone as Answer.Ok).value.filter { it.id != me && !it.disabled }
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Share “$mapName”") },
        text = {
            Column {
                val listed = people
                when {
                    listed == null && problem == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    listed != null && listed.isEmpty() -> Text(
                        "There is nobody else on this server yet. Administrator makes the accounts.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    listed != null -> {
                        Text(
                            "Whoever you share it with sees the map, and every change you make to it. Only you can change it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                        Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                            for (person in listed) {
                                PersonRow(person, shared = person.id in chosen, enabled = !saving) { on ->
                                    if (on) {
                                        if (person.id !in chosen) chosen += person.id
                                    } else {
                                        chosen.remove(person.id)
                                    }
                                }
                            }
                        }
                    }
                }
                problem?.let { Note(AppIcons.Error, it, Modifier.padding(top = 8.dp), error = true) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = people != null && !saving,
                onClick = {
                    saving = true
                    problem = null
                    scope.launch {
                        val known = people.orEmpty().mapTo(HashSet()) { it.id }
                        val failure = sync.share(mapId, chosen.filter { it in known }.map { ShareSpec(it) })
                        saving = false
                        if (failure == null) onDismiss() else problem = failure
                    }
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") } },
    )
}

@Composable
private fun PersonRow(person: UserInfo, shared: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .toggleable(value = shared, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 6.dp, horizontal = 4.dp),
    ) {
        Icon(AppIcons.Person, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(person.displayName, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(person.username, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = shared, onCheckedChange = null, enabled = enabled)
    }
}

// --------map from the server-----------------------------------------

@Composable
fun FetchDialog(graph: AppGraph, entry: MapEntry, onFetched: (mapId: String) -> Unit, onDismiss: () -> Unit) {
    val sync = graph.sync
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(SyncMode.Auto) }
    var fetching by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val mine = entry.role == MapRole.Owner

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Get “${entry.name}”") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    if (mine) {
                        "A copy of your map is downloaded on the device."
                    } else {
                        "${entry.owner.displayName} shared this map with you to look at. A copy is downloaded on this device."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                GroupTitle("Keep it in step with the server")
                Option(
                    title = "Automatically",
                    subtitle = if (mine) "Changes from the server and from this device are automatically synced" else "Changes arrive automatically",
                    selected = mode == SyncMode.Auto,
                    onSelect = { mode = SyncMode.Auto },
                )
                Option(
                    title = "Manually",
                    subtitle = if (mine) "Changes are fetched and sent when you press Sync" else "Changes are fetched when you press Sync",
                    selected = mode == SyncMode.Manual,
                    onSelect = { mode = SyncMode.Manual },
                )
                problem?.let { Note(AppIcons.Error, it, Modifier.padding(top = 8.dp), error = true) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !fetching,
                onClick = {
                    fetching = true
                    problem = null
                    scope.launch {
                        val failure = sync.fetch(entry, mode)
                        fetching = false
                        if (failure == null) onFetched(entry.id) else problem = failure
                    }
                },
            ) { Text(if (fetching) "Getting it…" else "Get") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
