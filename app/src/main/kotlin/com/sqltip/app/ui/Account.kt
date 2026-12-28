package com.sqltip.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sqltip.app.AppViewModel
import com.sqltip.app.data.FirebaseConfig
import com.sqltip.app.data.googleIdToken

private const val PRIVACY_URL = "https://sqltip.web.app/#/privacy"

/** Shown before logging out would throw away progress that has not reached the account. */
@Composable
fun UnsyncedDialog(model: AppViewModel, close: () -> Unit) = Confirm(
    "Not synced yet",
    "Some progress has not reached your account. If you log out now, it is lost.",
    "Log out anyway", "Stay logged in", close,
) {
    close()
    model.signOut(true) {}
}

/** In the header of every tab: "Log in" while logged out, an avatar with the initial and its menu while logged in. */
@Composable
fun AccountButton(model: AppViewModel) {
    val sync = model.sync ?: return
    val account by sync.account.collectAsState()
    var menu by remember { mutableStateOf(false) }
    var unsynced by rememberSaveable { mutableStateOf(false) }
    val user = account.user
    val colors = MaterialTheme.colorScheme
    if (user == null) {
        GameButton("Log in", { model.accountMessage = null; model.open("login") }, Modifier.padding(end = 4.dp).testTag("header-login"), secondary = true)
    } else Box(Modifier.padding(end = 4.dp)) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(colors.primary).clickable(role = Role.Button) { menu = true }
                .testTag("avatar").semantics { contentDescription = "Account: ${user.email}" },
            contentAlignment = Alignment.Center,
        ) {
            Text(user.email.trim().take(1).uppercase().ifEmpty { "?" }, color = colors.onPrimary, style = MaterialTheme.typography.titleLarge)
        }
        DropdownMenu(menu, onDismissRequest = { menu = false }) {
            Text("Logged in as ${user.email}", Modifier.widthIn(max = 260.dp).padding(horizontal = 16.dp, vertical = 8.dp))
            HorizontalDivider()
            DropdownMenuItem(text = { Text("Profile") }, onClick = { menu = false; model.tab("profile") })
            DropdownMenuItem(text = { Text("Log out") }, onClick = { menu = false; model.signOut(false) { unsynced = true } })
        }
    }
    if (unsynced) UnsyncedDialog(model) { unsynced = false }
}

@Composable
private fun Segment(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier.clip(shape).background(if (selected) colors.surfaceContainerLow else colors.surfaceContainerHighest)
            .then(if (selected) Modifier.border(2.dp, colors.primary, shape) else Modifier)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this[androidx.compose.ui.semantics.SemanticsProperties.Selected] = selected }
            .padding(vertical = 14.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = if (selected) colors.primary else colors.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/** Email or Google, or carry on as a guest. */
@Composable
fun LoginScreen(model: AppViewModel, create: Boolean) {
    var creating by rememberSaveable { mutableStateOf(create) }
    var email by rememberSaveable { mutableStateOf("") }
    // Deliberately not saveable: a password is never written to saved state.
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val links = LocalUriHandler.current
    val account = model.sync?.account?.collectAsState()?.value
    val busy = model.accountBusy
    val available = model.sync != null
    // Also covers a login that finishes while this screen is open.
    fun leave() {
        if (model.route.startsWith("login")) model.back()
    }
    LaunchedEffect(account?.user != null) { if (account?.user != null) leave() }
    val focus = LocalFocusManager.current
    val answer = remember { BringIntoViewRequester() }
    // The answer to a submit must not stay hidden behind the keyboard.
    fun submit() {
        focus.clearFocus()
        model.signIn(email, password, creating) { leave() }
    }
    LaunchedEffect(model.accountMessage) { if (model.accountMessage != null) answer.bringIntoView() }
    val title = if (creating) "Create account" else "Log in"

    Page(title, onClose = { model.back() }) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (!cramped()) Mascot(Mood.HAPPY, 80.dp)
                Row(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(16.dp)).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Segment("Log in", !creating, Modifier.weight(1f).testTag("mode-login")) { creating = false; model.accountMessage = null }
                    Segment("Create account", creating, Modifier.weight(1f).testTag("mode-create")) { creating = true; model.accountMessage = null }
                }
                if (account?.expired == true) Text("Your session ended. Log in again to keep syncing. Progress on this device is kept; logging in with a different account removes it.")
                if (FirebaseConfig.GOOGLE_SIGN_IN) {
                    GameButton(
                        "Continue with Google", { focus.clearFocus(); model.signInWithGoogle({ googleIdToken(context) }) { leave() } },
                        Modifier.fillMaxWidth(), enabled = available && !busy, secondary = true,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        HorizontalDivider(Modifier.weight(1f))
                        Text("or", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        HorizontalDivider(Modifier.weight(1f))
                    }
                }
                OutlinedTextField(
                    email, { email = it }, label = { Text("Email") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().testTag("email").semantics { contentType = ContentType.EmailAddress + ContentType.Username },
                )
                OutlinedTextField(
                    password, { password = it }, label = { Text("Password") }, singleLine = true,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (available) submit() }),
                    trailingIcon = {
                        TextButton(
                            onClick = { visible = !visible },
                            modifier = Modifier.semantics { contentDescription = if (visible) "Hide password" else "Show password" },
                        ) { Text(if (visible) "Hide" else "Show") }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("password")
                        .semantics { contentType = if (creating) ContentType.NewPassword else ContentType.Password },
                )
                if (!creating) TextButton(onClick = { model.resetPassword(email) }, enabled = available) { Text("Forgot password?") }
                model.accountMessage?.let {
                    Text(it, color = if (model.accountSucceeded) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error, textAlign = TextAlign.Center, modifier = Modifier.bringIntoViewRequester(answer).testTag("account-message").semantics { liveRegion = LiveRegionMode.Polite })
                }
                if (!available) Text("Accounts are unavailable right now. You can keep learning as a guest.")
                GameButton(
                    when {
                        busy && creating -> "Creating account..."
                        busy -> "Logging in..."
                        else -> title
                    },
                    ::submit, Modifier.fillMaxWidth().testTag("submit-login"), enabled = available && !busy,
                )
                Text("Your email is used only to log in.", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { links.openUri(PRIVACY_URL) }) { Text("Privacy") }
                TextButton(onClick = { model.back() }) { Text("Continue as guest") }
            }
        }
    }
}
