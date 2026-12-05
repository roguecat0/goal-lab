package dev.littleoften

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Log in / create account. [onSubmit] throws with a user-facing message on failure. */
@Composable fun LoginScreen(
    builtInUrl: String?,
    onSubmit: suspend (url: String, username: String, password: String, create: Boolean) -> Unit,
) {
    var create by rememberSaveable { mutableStateOf(false) }
    var url by rememberSaveable { mutableStateOf(builtInUrl ?: "https://") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val mismatch = create && repeat.isNotEmpty() && repeat != password
    val ready = !busy && username.isNotBlank() && password.isNotEmpty() && url.length > 8 && (!create || (repeat == password && password.length >= 8))
    fun submit() {
        if (!ready) return
        focus.clearFocus()
        busy = true; error = null
        scope.launch {
            try { onSubmit(url, username, password, create) }
            catch (e: Exception) { if (e is CancellationException) throw e; error = e.message?.takeIf { it.length < 200 } ?: "That didn't work. Please try again." }
            finally { busy = false }
        }
    }
    PageColumn(Modifier.safeDrawingPadding().imePadding()) {
        Space(32)
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
            Icon(Icons.Outlined.Spa, null, Modifier.padding(18.dp).size(32.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Space(32)
        Heading(if (create) "Create your\naccount." else "Welcome\nback.", size = 44)
        Space(16)
        Muted(if (create) "Join the shared goal, log your conversations with strangers, and see how you rank on the leaderboard." else "Log in to log your conversations and see the leaderboard.", size = 16)
        Space(32)
        val password_ = if (showPassword) VisualTransformation.None else PasswordVisualTransformation()
        if (builtInUrl == null) {
            OutlinedTextField(url, { url = it.trim() }, label = { Text("Server address") }, singleLine = true, enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next), modifier = Modifier.fillMaxWidth())
            Space(12)
        }
        OutlinedTextField(username, { username = it.trim().lowercase() }, label = { Text("Username") }, singleLine = true, enabled = !busy,
            supportingText = if (create) ({ Text("3–32 letters, numbers, dots, dashes or underscores") }) else null,
            leadingIcon = { Icon(Icons.Outlined.Person, null) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next, autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth())
        Space(12)
        OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true, enabled = !busy,
            visualTransformation = password_, leadingIcon = { Icon(Icons.Outlined.Lock, null) },
            supportingText = if (create) ({ Text("At least 8 characters") }) else null,
            trailingIcon = { IconButton(onClick = { showPassword = !showPassword }) { Icon(if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (showPassword) "Hide password" else "Show password") } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = if (create) ImeAction.Next else ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }), modifier = Modifier.fillMaxWidth())
        if (create) {
            Space(12)
            OutlinedTextField(repeat, { repeat = it }, label = { Text("Repeat password") }, singleLine = true, enabled = !busy,
                visualTransformation = password_, leadingIcon = { Icon(Icons.Outlined.Lock, null) }, isError = mismatch,
                supportingText = if (mismatch) ({ Text("Passwords don't match") }) else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }), modifier = Modifier.fillMaxWidth())
        }
        if (error != null) {
            Space(16)
            Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        Space(24)
        Box(contentAlignment = Alignment.Center) {
            PrimaryButton(if (busy) "" else if (create) "Create account" else "Log in", ::submit, enabled = ready)
            if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        Space(8)
        TextButton(onClick = { create = !create; error = null; repeat = "" }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(if (create) "Already have an account? Log in" else "New here? Create an account")
        }
    }
}
