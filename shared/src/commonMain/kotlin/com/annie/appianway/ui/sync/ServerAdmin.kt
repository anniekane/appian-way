package com.annie.appianway.ui.sync

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.annie.appianway.AppGraph
import com.annie.appianway.protocol.AccountRules
import com.annie.appianway.protocol.AdminMapEntry
import com.annie.appianway.protocol.CreateUserRequest
import com.annie.appianway.protocol.ServerSettingsRequest
import com.annie.appianway.protocol.UpdateUserRequest
import com.annie.appianway.protocol.UserInfo
import com.annie.appianway.protocol.UserRole
import com.annie.appianway.sync.Account
import com.annie.appianway.sync.Answer
import com.annie.appianway.sync.Connection
import com.annie.appianway.ui.common.ConfirmDialog
import com.annie.appianway.ui.common.GroupTitle
import com.annie.appianway.ui.common.NameDialog
import com.annie.appianway.ui.common.SwitchRow
import com.annie.appianway.ui.icons.AppIcons
import com.annie.appianway.util.formatBytes
import com.annie.appianway.util.relativeTime
import kotlinx.coroutines.launch

//admin controls: accounts, maps on the server
@Composable
internal fun AdminSection(graph: AppGraph, account: Account) {
    val sync = graph.sync
    val scope = rememberCoroutineScope()
    var people by remember { mutableStateOf<List<UserInfo>?>(null) }
    var maps by remember { mutableStateOf<List<AdminMapEntry>?>(null) }
    var registrationOpen by remember { mutableStateOf<Boolean?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<UserInfo?>(null) }
    var removing by remember { mutableStateOf<AdminMapEntry?>(null) }
    var renaming by remember { mutableStateOf(false) }
    val paused = sync.connection == Connection.Paused

    suspend fun load() {
        problem = null
        when (val answer = sync.ask { it.users() }) {
            is Answer.Ok -> people = answer.value
            is Answer.Failed -> problem = answer.reason
        }
        when (val answer = sync.ask { it.allMaps() }) {
            is Answer.Ok -> maps = answer.value
            is Answer.Failed -> problem = answer.reason
        }
        (sync.ask { it.info() } as? Answer.Ok)?.let { registrationOpen = it.value.registrationOpen }
    }
    val serverMapIds = sync.serverMaps.map { it.id }
    LaunchedEffect(account.user.id, sync.connection, serverMapIds) {
        if (sync.connection != Connection.Paused) load()
    }

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        problem?.let { Note(AppIcons.Error, it, error = true) }

        Column {
            GroupTitle("Users on this server")
            val listed = people
            if (listed == null) {
                if (paused) NotAsked() else if (problem == null) Loading()
            } else {
                for (person in listed) PersonLine(person, isYou = person.id == account.user.id, onClick = { editing = person })
            }
            TextButton(onClick = { adding = true }, enabled = !paused) {
                Icon(AppIcons.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Add a user")
            }
        }

        Column {
            GroupTitle("Every map on the server")
            Text(
                "As an admin you see which maps the server holds " +
                    "and you may remove maps from the server.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            val listed = maps
            when {
                listed == null -> if (paused) NotAsked() else if (problem == null) Loading()
                listed.isEmpty() -> Text("The server has no maps yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> for (map in listed) HeldMapLine(map, enabled = !paused, onRemove = { removing = map })
            }
        }

        Column {
            GroupTitle("The server")
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(account.serverName, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Server display name (on the sign-in page and in the apps)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { renaming = true }, enabled = !paused) { Text("Rename") }
            }
            Spacer(Modifier.height(4.dp))
            SwitchRow(
                title = "Let people sign themselves up",
                text = "Anyone who can reach the server can then make an account. While this is off, accounts can only be made on the server by an administrator.",
                checked = registrationOpen == true,
                enabled = registrationOpen != null && !paused,
                onCheckedChange = { open ->
                    registrationOpen = open
                    scope.launch {
                        when (val answer = sync.ask { it.updateServer(ServerSettingsRequest(registrationOpen = open)) }) {
                            is Answer.Ok -> registrationOpen = answer.value.registrationOpen
                            is Answer.Failed -> {
                                registrationOpen = !open
                                problem = answer.reason
                            }
                        }
                    }
                },
            )
        }
    }

    if (adding) {
        AddPersonDialog(
            graph = graph,
            onAdded = {
                adding = false
                scope.launch { load() }
            },
            onDismiss = { adding = false },
        )
    }
    editing?.let { person ->
        PersonDialog(
            graph = graph,
            person = person,
            isYou = person.id == account.user.id,
            mapsOwned = maps.orEmpty().count { it.owner.id == person.id },
            onChanged = {
                editing = null
                scope.launch {
                    load()
                    if (person.id == account.user.id) sync.refreshAccount()
                }
            },
            onDismiss = { editing = null },
        )
    }
    removing?.let { map ->
        ConfirmDialog(
            title = "Remove this map from the server?",
            text = "“${map.name}”, which belongs to ${map.owner.displayName}, will be gone from the server" +
                (if (map.sharedWith > 0) " for everyone it is shared with" else "") +
                ". The copies people have on their devices stay there, and are no longer synced.",
            confirmLabel = "Remove",
            destructive = true,
            onConfirm = {
                removing = null
                scope.launch {
                    when (val answer = sync.ask { it.removeMap(map.id) }) {
                        is Answer.Ok -> maps = answer.value
                        is Answer.Failed -> problem = answer.reason
                    }
                }
            },
            onDismiss = { removing = null },
        )
    }
    if (renaming) {
        NameDialog(
            title = "The server's name",
            initialName = account.serverName,
            confirmLabel = "Save",
            maxNameLength = 60,
            onConfirm = { name, _ ->
                renaming = false
                scope.launch {
                    problem = when (val answer = sync.ask { it.updateServer(ServerSettingsRequest(name = name)) }) {
                        is Answer.Ok -> sync.refreshAccount()
                        is Answer.Failed -> answer.reason
                    }
                }
            },
            onDismiss = { renaming = false },
        )
    }
}

@Composable
private fun Loading() {
    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.padding(8.dp).size(20.dp))
}

@Composable
private fun NotAsked() {
    Text(
        "Not shown in offline mode.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
    )
}

@Composable
private fun PersonLine(person: UserInfo, isYou: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Change this account", onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        Icon(
            if (person.isAdmin) AppIcons.ShieldPerson else AppIcons.Person,
            contentDescription = null,
            tint = if (person.disabled) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f) else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                person.displayName + if (isYou) " (you)" else "",
                style = MaterialTheme.typography.bodyLarge,
                color = if (person.disabled) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f) else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val notes = listOfNotNull(person.username, "administrator".takeIf { person.isAdmin }, "switched off".takeIf { person.disabled })
            Text(notes.joinToString(" - "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        Icon(AppIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun HeldMapLine(map: AdminMapEntry, enabled: Boolean, onRemove: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 8.dp, top = 4.dp, bottom = 4.dp)) {
        Column(Modifier.weight(1f)) {
            Text(map.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val points = if (map.pointCount == 1) "1 point" else "${map.pointCount} points"
            val shared = when (map.sharedWith) {
                0 -> "not shared"
                1 -> "shared with 1 person"
                else -> "shared with ${map.sharedWith} people"
            }
            Text(
                "${map.owner.displayName} - $points - ${formatBytes(map.bytes)} - $shared - changed ${relativeTime(map.updatedAt)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onRemove, enabled = enabled) {
            Icon(AppIcons.Delete, contentDescription = "Remove “${map.name}” from the server")
        }
    }
}

@Composable
private fun AddPersonDialog(graph: AppGraph, onAdded: () -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var username by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var admin by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }

    fun submit() {
        if (working) return
        val name = AccountRules.normalizeUsername(username)
        val failure = AccountRules.usernameProblem(name) ?: AccountRules.passwordProblem(password, name)
        if (failure != null) {
            problem = failure
            return
        }
        working = true
        scope.launch {
            val request = CreateUserRequest(name, displayName, password, if (admin) UserRole.Admin else UserRole.User)
            when (val answer = graph.sync.ask { it.createUser(request) }) {
                is Answer.Ok -> onAdded()
                is Answer.Failed -> {
                    problem = answer.reason
                    working = false
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text("Add a user") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "You choose initial password and tell user; they can change it once they are signed in.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it.take(AccountRules.MAX_DISPLAY_NAME_LENGTH) },
                    label = { Text("Name (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                PasswordField(password, { password = it }, "Password", supportingText = "At least ${AccountRules.MIN_PASSWORD_LENGTH} characters", onDone = ::submit)
                SwitchRow(
                    title = "Administrator",
                    text = "Can make and change accounts, remove maps from the server, and change its settings",
                    checked = admin,
                    onCheckedChange = { admin = it },
                )
                problem?.let { Note(AppIcons.Error, it, error = true) }
            }
        },
        confirmButton = { TextButton(onClick = ::submit, enabled = !working) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !working) { Text("Cancel") } },
    )
}

@Composable
private fun PersonDialog(graph: AppGraph, person: UserInfo, isYou: Boolean, mapsOwned: Int, onChanged: () -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var displayName by remember { mutableStateOf(person.displayName) }
    var admin by remember { mutableStateOf(person.isAdmin) }
    var disabled by remember { mutableStateOf(person.disabled) }
    var newPassword by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var signedOut by remember { mutableStateOf(false) }

    fun save() {
        if (working) return
        if (newPassword.isNotEmpty()) {
            AccountRules.passwordProblem(newPassword, person.username)?.let {
                problem = it
                return
            }
        }
        val change = UpdateUserRequest(
            displayName = displayName.takeIf { it.trim() != person.displayName },
            role = (if (admin) UserRole.Admin else UserRole.User).takeIf { admin != person.isAdmin },
            disabled = disabled.takeIf { it != person.disabled },
            password = newPassword.takeIf { it.isNotEmpty() },
        )
        if (change == UpdateUserRequest()) {
            onDismiss()
            return
        }
        working = true
        scope.launch {
            when (val answer = graph.sync.ask { it.updateUser(person.id, change) }) {
                is Answer.Ok -> onChanged()
                is Answer.Failed -> {
                    problem = answer.reason
                    working = false
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text(person.username) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it.take(AccountRules.MAX_DISPLAY_NAME_LENGTH) },
                    label = { Text("Name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth(),
                )
                SwitchRow(
                    title = "Administrator",
                    text = "Can make and change accounts, remove maps from the server, and change its settings",
                    checked = admin,
                    onCheckedChange = { admin = it },
                )
                if (!isYou) {
                    SwitchRow(
                        title = "Switched off",
                        text = "The account cannot sign in, and is signed out everywhere.",
                        checked = disabled,
                        onCheckedChange = { disabled = it },
                    )
                }
                if (isYou) {
                    Text(
                        "Your own password is changed on the account page (“Change password”).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    PasswordField(
                        value = newPassword,
                        onValueChange = { newPassword = it },
                        label = "New password",
                        supportingText = "Leave empty to keep the password as it is. A new one signs the account out on every device.",
                        onDone = ::save,
                    )
                }
                problem?.let { Note(AppIcons.Error, it, error = true) }
                if (!isYou) {
                    TextButton(
                        onClick = {
                            working = true
                            scope.launch {
                                when (val answer = graph.sync.ask { it.endSessionsOf(person.id) }) {
                                    is Answer.Ok -> signedOut = true
                                    is Answer.Failed -> problem = answer.reason
                                }
                                working = false
                            }
                        },
                        enabled = !working && !signedOut,
                    ) {
                        Icon(AppIcons.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (signedOut) "Signed out on every device" else "Sign out on every device")
                    }
                    TextButton(onClick = { removing = true }, enabled = !working, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                        Icon(AppIcons.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Remove this account")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = ::save, enabled = !working) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !working) { Text("Cancel") } },
    )

    if (removing) {
        val inherited = when (mapsOwned) {
            0 -> ""
            1 -> " The map they have on the server becomes yours, same sharing settings."
            else -> " The $mapsOwned maps they have on the server become yours, same sharing settings."
        }
        ConfirmDialog(
            title = "Remove ${person.displayName}'s account?",
            text = "They will no longer be able to sign in, and the maps shared with them are no longer shared with them.$inherited",
            confirmLabel = "Remove",
            destructive = true,
            onConfirm = {
                removing = false
                working = true
                scope.launch {
                    when (val answer = graph.sync.ask { it.removeUser(person.id) }) {
                        is Answer.Ok -> onChanged()
                        is Answer.Failed -> {
                            problem = answer.reason
                            working = false
                        }
                    }
                }
            },
            onDismiss = { removing = false },
        )
    }
}
