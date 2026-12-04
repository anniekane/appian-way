package com.annie.appianway.ui.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.annie.appianway.AppGraph
import com.annie.appianway.protocol.SessionInfo
import com.annie.appianway.sync.Account
import com.annie.appianway.sync.Answer
import com.annie.appianway.sync.Connection
import com.annie.appianway.ui.common.GroupTitle
import com.annie.appianway.ui.icons.AppIcons
import com.annie.appianway.util.relativeTime
import kotlinx.coroutines.launch

@Composable
internal fun DevicesSection(graph: AppGraph, account: Account, asked: Int = 0) {
    val sync = graph.sync
    val scope = rememberCoroutineScope()
    val paused = sync.connection == Connection.Paused
    var sessions by remember { mutableStateOf<List<SessionInfo>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var signingOut by remember { mutableStateOf<SigningOut?>(null) }

    suspend fun load() {
        when (val answer = sync.ask { it.sessions() }) {
            is Answer.Ok -> {
                sessions = answer.value
                problem = null
            }
            is Answer.Failed -> problem = answer.reason
        }
    }
    LaunchedEffect(account.user.id, sync.connection, asked) {
        if (sync.connection != Connection.Paused) load()
    }

    Column {
        GroupTitle("Where you are signed in")
        problem?.let { Note(AppIcons.Error, it, Modifier.padding(start = 8.dp, bottom = 4.dp), error = true) }
        val listed = sessions
        when {
            listed == null && paused -> Text(
                "Not shown in offline mode.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            )
            listed == null -> if (problem == null) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.padding(8.dp).size(20.dp))
            else -> {
                for (session in listed) {
                    DeviceRow(
                        session = session,
                        enabled = !paused,
                        onSignOut = { signingOut = SigningOut(session.id, "“${session.client}” is signed out. Maps already downloaded remain on the device.") },
                    )
                }
                if (listed.count { !it.current } > 1) {
                    TextButton(
                        onClick = { signingOut = SigningOut(null, "Every device but this one is signed out. Maps already downloaded remain on those devices.") },
                        enabled = !paused,
                    ) {
                        Icon(AppIcons.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Sign out everywhere else")
                    }
                }
                Text(
                    "An unused or unknown device may be signed out here. Maps already downloaded remain on those devices. " +
                        "If the device is unknown, change your password as well.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp, top = 4.dp),
                )
            }
        }
    }

    signingOut?.let { target ->
        SignOutElsewhereDialog(
            graph = graph,
            target = target,
            onDone = { left ->
                sessions = left
                problem = null
                signingOut = null
            },
            onDismiss = {
                signingOut = null
                scope.launch { load() }
            },
        )
    }
}

private class SigningOut(val sessionId: String?, val whatHappens: String)

@Composable
private fun SignOutElsewhereDialog(graph: AppGraph, target: SigningOut, onDone: (List<SessionInfo>) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }

    fun submit() {
        if (working || password.isEmpty()) return
        working = true
        problem = null
        scope.launch {
            when (val answer = graph.sync.ask { it.endSessions(password, target.sessionId) }) {
                is Answer.Ok -> onDone(answer.value)
                is Answer.Failed -> {
                    problem = answer.reason
                    working = false
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text(if (target.sessionId == null) "Sign out everywhere else?" else "Sign this device out?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(target.whatHappens, style = MaterialTheme.typography.bodyMedium)
                PasswordField(password, { password = it }, "Your password", supportingText = "Asked for so that only you can do this", onDone = ::submit)
                problem?.let { Note(AppIcons.Error, it, error = true) }
            }
        },
        confirmButton = { TextButton(onClick = ::submit, enabled = !working && password.isNotEmpty()) { Text("Sign out") } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !working) { Text("Cancel") } },
    )
}

@Composable
private fun DeviceRow(session: SessionInfo, enabled: Boolean, onSignOut: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 8.dp, top = 4.dp, bottom = 4.dp)) {
        Icon(
            if (session.current) AppIcons.CheckCircle else AppIcons.Lock,
            contentDescription = null,
            tint = if (session.current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(session.client, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                (if (session.current) "This device" else "Last used ${relativeTime(session.lastUsedAt)}") + " - signed in ${relativeTime(session.createdAt)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!session.current) {
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = onSignOut, enabled = enabled) { Text("Sign out") }
        }
    }
}
