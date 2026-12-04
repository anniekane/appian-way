package com.annie.appianway.ui.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.annie.appianway.AppGraph
import com.annie.appianway.protocol.AccountRules
import com.annie.appianway.protocol.MapEntry
import com.annie.appianway.protocol.MapRole
import com.annie.appianway.sync.Account
import com.annie.appianway.sync.Answer
import com.annie.appianway.sync.Connection
import com.annie.appianway.ui.common.BackHandler
import com.annie.appianway.ui.common.GroupTitle
import com.annie.appianway.ui.common.NameDialog
import com.annie.appianway.ui.common.SwitchRow
import com.annie.appianway.ui.icons.AppIcons
import kotlinx.coroutines.launch

@Stable
class ServerUi {
    var showing by mutableStateOf(false)
        private set

    fun open() {
        showing = true
    }

    fun close() {
        showing = false
    }
}

// screen when signing into server
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerScreen(graph: AppGraph, onOpenMap: (String) -> Unit, onExit: () -> Unit) {
    val sync = graph.sync
    val account = sync.account
    BackHandler(onBack = onExit)
    LaunchedEffect(account?.user?.id) { if (account != null) sync.refreshAccount() }
    var devicesAsked by remember { mutableStateOf(0) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(account?.serverName ?: "Your server", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onExit) { Icon(AppIcons.ArrowBack, contentDescription = "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                verticalArrangement = Arrangement.spacedBy(20.dp),
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                if (account == null) {
                    if (graph.offlineMode) {
                        Note(AppIcons.CloudOff, "Offline mode is on, so the app cannot reach a server. This can be switched off in Settings.")
                    } else {
                        SignInForm(graph, Modifier.fillMaxWidth())
                    }
                } else {
                    AccountSection(graph, account, onPasswordChanged = { devicesAsked++ })
                    FetchableSection(graph, onOpenMap)
                    DevicesSection(graph, account, asked = devicesAsked)
                    if (account.user.isAdmin) AdminSection(graph, account)
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

// ---------account-------------------------------

@Composable
private fun AccountSection(graph: AppGraph, account: Account, onPasswordChanged: () -> Unit) {
    val sync = graph.sync
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf(false) }
    var changingPassword by remember { mutableStateOf(false) }
    var signingOut by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var syncingAll by remember { mutableStateOf(false) }
    val paused = sync.connection == Connection.Paused

    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.AccountCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(account.user.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        account.user.username + if (account.user.isAdmin) " - administrator" else "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                    Text(account.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(12.dp))
            ConnectionLine(sync.connection)
            var localNetworkBlocked by rememberLocalNetworkBlocked(graph)
            if (localNetworkBlocked && sync.connection == Connection.Unreachable) {
                LocalNetworkNote(graph, onAllowed = { localNetworkBlocked = false }, modifier = Modifier.padding(top = 6.dp))
            }
            var wasBlocked by remember { mutableStateOf(localNetworkBlocked) }
            LaunchedEffect(localNetworkBlocked) {
                if (wasBlocked && !localNetworkBlocked) sync.connectionRegained()
                wasBlocked = localNetworkBlocked
            }
            problem?.let { Note(AppIcons.Error, it, Modifier.padding(top = 6.dp), error = true) }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(
                    onClick = {
                        syncingAll = true
                        problem = null
                        scope.launch {
                            problem = sync.syncAll()
                            syncingAll = false
                        }
                    },
                    enabled = !paused && !syncingAll,
                ) {
                    Icon(AppIcons.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Sync everything now")
                }
                OutlinedButton(onClick = { signingOut = true }) { Text("Sign out") }
            }
            Row {
                TextButton(onClick = { renaming = true }, enabled = !paused) { Text("Change your name") }
                TextButton(onClick = { changingPassword = true }, enabled = !paused) { Text("Change password") }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            SwitchRow(
                title = "Sync new maps",
                text = "A map you make on this device is put on the server at once, and changes will continue to sync automatically. " +
                    "Every map can be set to sync or not from the map's own menu.",
                checked = sync.syncNewMaps,
                onCheckedChange = sync::updateSyncNewMaps,
            )
        }
    }

    if (renaming) {
        NameDialog(
            title = "Your name",
            initialName = account.user.displayName,
            confirmLabel = "Save",
            nameLabel = "What others on the server see you as",
            maxNameLength = AccountRules.MAX_DISPLAY_NAME_LENGTH,
            onConfirm = { name, _ ->
                renaming = false
                scope.launch {
                    problem = when (val answer = sync.ask { it.rename(name) }) {
                        is Answer.Failed -> answer.reason
                        is Answer.Ok -> sync.refreshAccount()
                    }
                }
            },
            onDismiss = { renaming = false },
        )
    }
    if (changingPassword) ChangePasswordDialog(graph, account, onChanged = onPasswordChanged, onDismiss = { changingPassword = false })
    if (signingOut) SignOutDialog(graph, onDismiss = { signingOut = false })
}

@Composable
private fun ConnectionLine(connection: Connection) {
    val (icon, text) = when (connection) {
        Connection.Online -> AppIcons.CloudDone to "Connected. Maps on automatic are kept in sync as changes are made."
        Connection.Connecting -> AppIcons.Sync to "Connecting…"
        Connection.Unreachable -> AppIcons.CloudOff to "The server cannot be reached right now."
        Connection.Paused -> AppIcons.CloudOff to "Offline mode is on, so nothing is synced. Switch off in Settings."
        Connection.SignedOut, Connection.SessionEnded -> AppIcons.CloudOff to "Not signed in."
    }
    Note(icon, text, error = false)
}

@Composable
private fun ChangePasswordDialog(graph: AppGraph, account: Account, onChanged: () -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }

    fun submit() {
        if (working) return
        val failure = AccountRules.passwordProblem(new, account.user.username) ?: "The two new passwords are not the same.".takeIf { new != repeated }
        if (failure != null) {
            problem = failure
            return
        }
        working = true
        scope.launch {
            when (val answer = graph.sync.ask { it.changePassword(current, new) }) {
                is Answer.Ok -> {
                    onChanged()
                    onDismiss()
                }
                is Answer.Failed -> {
                    problem = answer.reason
                    working = false
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text("Change password") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Your other devices will be signed out, and have to sign in again with the new password.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PasswordField(current, { current = it }, "Current password", imeAction = androidx.compose.ui.text.input.ImeAction.Next)
                PasswordField(new, { new = it }, "New password", supportingText = "At least ${AccountRules.MIN_PASSWORD_LENGTH} characters", imeAction = androidx.compose.ui.text.input.ImeAction.Next)
                PasswordField(repeated, { repeated = it }, "New password, once more", onDone = ::submit)
                problem?.let { Note(AppIcons.Error, it, error = true) }
            }
        },
        confirmButton = { TextButton(onClick = ::submit, enabled = !working) { Text("Change") } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !working) { Text("Cancel") } },
    )
}

@Composable
private fun SignOutDialog(graph: AppGraph, onDismiss: () -> Unit) {
    val sync = graph.sync
    var removeMaps by remember { mutableStateOf(sync.tiedToHost) }
    val synced = sync.links.size
    val unsent = sync.links.values.count { it.dirty && it.role.canEdit }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sign out?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Nothing is synced until you sign in again.")
                if (synced > 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .toggleable(value = removeMaps, role = Role.Checkbox, onValueChange = { removeMaps = it }),
                    ) {
                        Checkbox(checked = removeMaps, onCheckedChange = null, modifier = Modifier.padding(8.dp))
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text(
                                if (synced == 1) "Also remove the synced map from this device" else "Also remove the $synced synced maps from this device",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                "Maps that are not synced will stay on the device regardless.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (removeMaps && unsent > 0) {
                        Note(
                            AppIcons.Error,
                            if (unsent == 1) "One of them has changes that have not reached the server yet. Sync first so changes are not lost."
                            else "$unsent of them have changes that have not reached the server yet. Sync first so changes are not lost.",
                            error = true,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    sync.signOut(removeMaps)
                },
            ) { Text("Sign out") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// --------server owns, not device---------------------

@Composable
private fun FetchableSection(graph: AppGraph, onOpenMap: (String) -> Unit) {
    val sync = graph.sync
    var fetching by remember { mutableStateOf<MapEntry?>(null) }
    val offered = sync.fetchable
    val paused = sync.connection == Connection.Paused

    Column {
        GroupTitle("On the server, not on this device")
        if (offered.isEmpty()) {
            Text(
                when {
                    !sync.serverMapsKnown -> when (sync.connection) {
                        Connection.Paused -> "Not looked up in offline mode."
                        Connection.Unreachable -> "Your server cannot be reached."
                        else -> "Asking the server…"
                    }
                    sync.serverMaps.isEmpty() ->
                        "No maps available on the server."
                    else -> "Every map you have on the server, and every map shared with you, is already on this device."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            for (entry in offered) {
                ServerMapRow(entry, enabled = !paused, onGet = { fetching = entry })
            }
        }
    }

    fetching?.let { entry ->
        FetchDialog(
            graph = graph,
            entry = entry,
            onFetched = { mapId ->
                fetching = null
                onOpenMap(mapId)
            },
            onDismiss = { fetching = null },
        )
    }
}

@Composable
internal fun ServerMapRow(entry: MapEntry, enabled: Boolean, onGet: () -> Unit, modifier: Modifier = Modifier) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Icon(
            if (entry.role == MapRole.Owner) AppIcons.Cloud else AppIcons.Group,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(describe(entry), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        FilledTonalButton(onClick = onGet, enabled = enabled) {
            Icon(AppIcons.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Get")
        }
    }
}

internal fun describe(entry: MapEntry): String {
    val points = if (entry.pointCount == 1) "1 point" else "${entry.pointCount} points"
    return when (entry.role) {
        MapRole.Owner -> "Yours - $points"
        MapRole.Viewer -> "Shared by ${entry.owner.displayName} - view only - $points"
    }
}
