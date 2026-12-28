package com.sqltip.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.sqltip.app.AppViewModel
import com.sqltip.app.data.googleIdToken
import com.sqltip.app.sync.SyncEngine
import com.sqltip.app.sync.SyncStatus

private enum class Dialog { NONE, DELETE, UNSYNCED, REMOVE }

/** Optional account: guests keep full use of the app. */
@Composable
fun AccountSection(model: AppViewModel, sync: SyncEngine) {
    val account by sync.account.collectAsState()
    var dialog by rememberSaveable { mutableStateOf(Dialog.NONE) }
    fun open(next: Dialog) {
        model.accountMessage = null
        dialog = next
    }
    val close = { open(Dialog.NONE) }
    val user = account.user

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Account", style = MaterialTheme.typography.titleMedium)
        if (user != null) {
            Text("Logged in as ${user.email}")
            Text(
                when (account.status) {
                    SyncStatus.SYNCING -> "Syncing..."
                    SyncStatus.SYNCED -> "Progress is synced."
                    SyncStatus.OFFLINE -> "Not synced: no connection. Your progress is safe here and will sync later."
                    SyncStatus.OUTDATED -> "Your account was saved by a newer version. Update the app to sync."
                    SyncStatus.IDLE -> "Waiting to sync."
                },
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("syncStatus").semantics { liveRegion = LiveRegionMode.Polite },
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { model.signOut(false) { open(Dialog.UNSYNCED) } }, enabled = !model.accountBusy) { Text("Log out") }
                OutlinedButton(onClick = model::syncNow, enabled = !model.accountBusy) { Text("Sync now") }
                TextButton(onClick = { open(Dialog.DELETE) }) { Text("Delete account") }
            }
        } else {
            Text(
                if (account.expired) "Your session ended. Log in again to keep syncing. Progress on this device is kept; logging in with a different account removes it."
                else "Optional: log in to keep your progress across devices.",
                style = MaterialTheme.typography.bodyMedium,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { model.accountMessage = null; model.open("login") }, modifier = Modifier.testTag("account-login")) { Text("Log in") }
                OutlinedButton(onClick = { model.accountMessage = null; model.open("login/create") }) { Text("Create account") }
                if (account.expired) TextButton(onClick = { open(Dialog.REMOVE) }) { Text("Remove from this device") }
            }
        }
        if (dialog == Dialog.NONE) model.accountMessage?.let { Text(it) }
    }

    when (dialog) {
        Dialog.NONE -> Unit
        Dialog.DELETE -> DeleteDialog(model, user?.google == true, close)
        Dialog.UNSYNCED -> UnsyncedDialog(model, close)
        Dialog.REMOVE -> Confirm(
            "Remove from this device?",
            "Progress that was not synced is lost. The account itself is not changed.",
            "Remove", "Cancel", close,
        ) {
            close()
            model.removeAccountData()
        }
    }
}

@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, label = { Text("Password") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        modifier = Modifier.testTag("password"),
    )
}

@Composable
private fun DeleteDialog(model: AppViewModel, google: Boolean, close: () -> Unit) {
    var password by remember { mutableStateOf("") }
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Delete account?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("This deletes your login, your progress in the cloud and the copy on this device. It cannot be undone.")
                if (!google) PasswordField(password) { password = it } else Text("Google asks you to confirm.")
                model.accountMessage?.let { Text(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    model.deleteAccount(password, if (google) ({ googleIdToken(context) }) else null, close)
                },
                enabled = !model.accountBusy && (google || password.isNotEmpty()),
            ) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Keep account") } },
    )
}
