package com.annie.appianway.ui.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.annie.appianway.AppGraph
import com.annie.appianway.platform.rememberLocalNetworkPermissionRequest
import com.annie.appianway.protocol.AccountRules
import com.annie.appianway.sync.Connection
import com.annie.appianway.sync.ServerLookup
import com.annie.appianway.ui.common.Option
import com.annie.appianway.ui.icons.AppIcons
import kotlinx.coroutines.launch

@Composable
fun SignInForm(graph: AppGraph, modifier: Modifier = Modifier) {
    val sync = graph.sync
    val scope = rememberCoroutineScope()
    val remembered = sync.lastAccount
    val ownAddress = sync.hostAddress
    var address by remember { mutableStateOf(ownAddress ?: remembered?.address.orEmpty()) }
    var found by remember { mutableStateOf<ServerLookup.Found?>(null) }
    var looking by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var registerChosen by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf(remembered?.user?.username.orEmpty()) }
    var displayName by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    var setupCode by remember { mutableStateOf("") }
    var localNetworkBlocked by rememberLocalNetworkBlocked(graph)
    var unanswered by remember { mutableStateOf(false) }

    fun lookUp() {
        if (looking || address.isBlank()) return
        looking = true
        problem = null
        unanswered = false
        scope.launch {
            when (val result = sync.lookUp(address)) {
                is ServerLookup.Found -> {
                    found = result
                    address = result.address
                }
                is ServerLookup.NotFound -> {
                    found = null
                    problem = result.reason
                    unanswered = result.unanswered
                }
            }
            looking = false
        }
    }
    val askForLocalNetwork = rememberLocalNetworkPermissionRequest {
        localNetworkBlocked = graph.platform.localNetwork.isBlocked()
        lookUp()
    }

    fun connect() {
        if (looking || address.isBlank()) return
        if (graph.platform.localNetwork.isBlocked() && isLocalAddress(address)) askForLocalNetwork() else lookUp()
    }
    LaunchedEffect(Unit) { if (address.isNotBlank()) connect() }

    val server = found
    val settingUp = server?.info?.setupNeeded == true
    val registering = registerChosen && !settingUp && server?.info?.registrationOpen == true
    val makingAccount = settingUp || registering
    val movedFrom = server?.movedFrom?.takeIf { !makingAccount }
    var sameServer by remember(server?.movedFrom) { mutableStateOf<Boolean?>(null) }

    fun submit() {
        val target = server ?: return
        if (working) return
        val name = AccountRules.normalizeUsername(username)
        val failure = if (makingAccount) {
            AccountRules.usernameProblem(name)
                ?: AccountRules.passwordProblem(password, name)
                ?: "The two passwords are not the same.".takeIf { password != repeated }
        } else {
            "Type your username and your password.".takeIf { name.isEmpty() || password.isEmpty() }
                ?: "Has your server moved here?".takeIf { movedFrom != null && sameServer == null }
        }
        if (failure != null) {
            problem = failure
            return
        }
        working = true
        problem = null
        scope.launch {
            val refused = when {
                settingUp -> sync.setUp(target.address, setupCode, name, displayName, password)
                registering -> sync.register(target.address, name, displayName, password)
                else -> sync.signIn(target.address, name, password, sameServerAsBefore = movedFrom != null && sameServer == true)
            }
            working = false
            if (refused != null) {
                problem = refused
                (sync.lookUp(target.address) as? ServerLookup.Found)?.let { if (found === target) found = it }
            }
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (sync.connection == Connection.SessionEnded) {
            Note(
                AppIcons.Info,
                "This device is no longer signed in: your password was changed, it was signed out from another of your devices, " +
                    "or it could not keep the session. Sign in again to sync your maps.",
            )
        }

        if (server == null) {
            if (ownAddress == null) {
                Text(
                    "An Appian Way server keeps your maps synced between your devices and shared between users.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text("Server address") },
                    placeholder = { Text("maps.example.org") },
                    singleLine = true,
                    enabled = !looking,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { connect() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            problem?.let { Note(AppIcons.Error, it, error = true) }
            if (localNetworkBlocked && unanswered) {
                LocalNetworkNote(
                    graph,
                    onAllowed = {
                        localNetworkBlocked = false
                        lookUp()
                    },
                )
            }
            if (ownAddress == null || problem != null) {
                Button(onClick = ::connect, enabled = !looking && address.isNotBlank()) {
                    if (looking) Spinner() else Text(if (ownAddress == null) "Connect" else "Try again")
                }
            } else if (looking) {
                Spinner()
            }
            return@Column
        }

        ServerCard(
            server,
            onChange = if (ownAddress == null) ({
                found = null
                problem = null
                registerChosen = false
                password = ""
                repeated = ""
                setupCode = ""
            }) else null,
        )
        if (!server.encrypted) {
            Note(
                AppIcons.Info,
                "This server is reached without encryption (http://): on the network you are on, your password and your maps travel in the open. " +
                    "Use it only on a home network.",
                error = true,
            )
            if (server.unfamiliar) {
                Note(
                    AppIcons.Error,
                    "This is not the server this device was signed in to at this address before.",
                    error = true,
                )
            }
        }

        if (movedFrom != null) {
            Column {
                Text(
                    "This server says it is the one this device was signed in to at ${movedFrom.substringAfter("://")}. " +
                        "The app can't check that itself. Has your server moved here?",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Option(
                    title = "Yes: keep syncing my maps with it",
                    subtitle = "The maps on this device that were synced with that server are synced with this one from now on.",
                    selected = sameServer == true,
                    enabled = !working,
                    onSelect = { sameServer = true },
                )
                Option(
                    title = "No: keep my maps on this device only",
                    subtitle = "None of them are sent to this server. Choose this if you aren't sure.",
                    selected = sameServer == false,
                    enabled = !working,
                    onSelect = { sameServer = false },
                )
            }
        }

        Text(
            when {
                settingUp -> "This server is new. Make its first account: the administrator (who makes the accounts for everyone else)."
                registering -> "Make an account on this server."
                else -> "Sign in with your account on this server."
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        if (settingUp) {
            OutlinedTextField(
                value = setupCode,
                onValueChange = { setupCode = it },
                label = { Text("Setup code") },
                supportingText = { Text("The server printed it when it was started, and put it in setup-code.txt in its data folder.") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("Username") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        if (makingAccount) {
            OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it.take(AccountRules.MAX_DISPLAY_NAME_LENGTH) },
                label = { Text("Your name (optional)") },
                supportingText = { Text("What others on the server see you as") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        PasswordField(
            value = password,
            onValueChange = { password = it },
            label = "Password",
            supportingText = if (makingAccount) "At least ${AccountRules.MIN_PASSWORD_LENGTH} characters" else null,
            imeAction = if (makingAccount) ImeAction.Next else ImeAction.Done,
            onDone = ::submit,
        )
        if (makingAccount) {
            PasswordField(value = repeated, onValueChange = { repeated = it }, label = "Password again", imeAction = ImeAction.Done, onDone = ::submit)
        }
        problem?.let { Note(AppIcons.Error, it, error = true) }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = ::submit, enabled = !working) {
                if (working) {
                    Spinner()
                } else {
                    Text(
                        when {
                            settingUp -> "Set up the server"
                            registering -> "Create account"
                            else -> "Sign in"
                        },
                    )
                }
            }
            if (!settingUp && server.info.registrationOpen) {
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { registerChosen = !registering; problem = null }, enabled = !working) {
                    Text(if (registering) "I have an account" else "Create an account")
                }
            }
        }
        if (!settingUp && !server.info.registrationOpen) {
            Text(
                "No account yet? Accounts on this server are made by its administrator.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ServerCard(server: ServerLookup.Found, onChange: (() -> Unit)?) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)) {
            Icon(AppIcons.Dns, contentDescription = null, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                Text(server.info.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(server.address, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (onChange != null) TextButton(onClick = onChange) { Text("Change") }
        }
    }
}

@Composable
private fun Spinner() {
    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
}

@Composable
internal fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    imeAction: ImeAction = ImeAction.Done,
    onDone: () -> Unit = {},
) {
    var shown by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(it.take(AccountRules.MAX_PASSWORD_LENGTH)) },
        label = { Text(label) },
        supportingText = supportingText?.let { { Text(it) } },
        singleLine = true,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { shown = !shown }) {
                Icon(if (shown) AppIcons.VisibilityOff else AppIcons.Visibility, contentDescription = if (shown) "Hide the password" else "Show the password")
            }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = imeAction),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = modifier.fillMaxWidth(),
    )
}
