package dev.littleoften

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** [AppUpdater] as the app's [AppUpdates]: GitHub releases installed through Android's package installer. */
class AndroidAppUpdates(private val updater: AppUpdater) : AppUpdates {
    override val currentVersion: String get() = updater.currentVersion
    override val summary: StateFlow<String?> = updater.state.map { if (updater.enabled) updateSummary(updater, it) else null }
        .stateIn(CoroutineScope(SupervisorJob()), SharingStarted.Eagerly, null)
    override suspend fun checkOnLaunch(): String? = updater.check()?.version
    @Composable override fun Dialog(onDismiss: () -> Unit) = UpdateDialog(updater, onDismiss)
}

fun updateSummary(updater: AppUpdater, state: UpdateState): String = when (state) {
    is UpdateState.Available -> "Version ${state.release.version} is available"
    is UpdateState.Downloading -> "Downloading version ${state.release.version}…"
    is UpdateState.ReadyToInstall -> "Version ${state.release.version} is ready to install"
    UpdateState.Checking -> "Checking for updates…"
    UpdateState.UpToDate -> "Version ${updater.currentVersion} · Up to date"
    is UpdateState.Failed, UpdateState.Idle -> "Version ${updater.currentVersion} · Check for updates"
}

/** Check, download and install an update; the system installer asks for the final confirmation. */
@Composable fun UpdateDialog(updater: AppUpdater, onDismiss: () -> Unit) {
    val state by updater.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var canInstall by remember { mutableStateOf(updater.canInstall()) }
    // Re-check the install permission when the person comes back from the system settings screen.
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { canInstall = updater.canInstall() } }
    // Opening the dialog checks again, unless an update is already known or in progress.
    LaunchedEffect(Unit) {
        val current = updater.state.value
        if (current is UpdateState.Idle || current is UpdateState.UpToDate || (current is UpdateState.Failed && current.release == null)) updater.check(force = true)
    }
    val s = state
    val release = when (s) {
        is UpdateState.Available -> s.release
        is UpdateState.Downloading -> s.release
        is UpdateState.ReadyToInstall -> s.release
        is UpdateState.Failed -> s.release
        else -> null
    }
    AlertDialog(
        onDismissRequest = { if (s !is UpdateState.Downloading) { updater.dismissFailure(); onDismiss() } },
        icon = { Icon(Icons.Outlined.SystemUpdate, null) },
        title = { Text(if (release != null) "Update to ${release.version}" else "App updates") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when (s) {
                    UpdateState.Checking, UpdateState.Idle -> { LinearProgressIndicator(Modifier.fillMaxWidth()); Space(12); Muted("Checking for updates…") }
                    UpdateState.UpToDate -> Text("You have the latest version (${updater.currentVersion}).")
                    is UpdateState.Failed -> Text(s.message, color = MaterialTheme.colorScheme.error)
                    is UpdateState.Downloading -> {
                        if (s.progress != null) LinearProgressIndicator(progress = { s.progress }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
                        Space(12); Muted(s.progress?.let { "Downloading… ${(it * 100).toInt()}%" } ?: "Downloading…")
                    }
                    else -> {}
                }
                if (release != null && s !is UpdateState.Downloading) {
                    if (s is UpdateState.Failed) Space(16)
                    Muted("You have ${updater.currentVersion}. Your goals and settings are kept when you update.", size = 13)
                    if (release.notes.isNotBlank()) { Space(12); Text(release.notes.replace(Regex("[*`#]"), "").take(800), style = MaterialTheme.typography.bodyMedium) }
                    if (!canInstall) {
                        Space(16)
                        Text("First, allow Little Often to install updates: tap Allow, switch on \"Allow from this source\", then come back.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        },
        confirmButton = {
            when {
                release == null -> TextButton(enabled = s !is UpdateState.Checking, onClick = { scope.launch { updater.check(force = true) } }) { Text("Check again") }
                s is UpdateState.Downloading -> {}
                !canInstall -> TextButton(onClick = { updater.openInstallPermission(context) }) { Text("Allow") }
                s is UpdateState.ReadyToInstall -> TextButton(onClick = { updater.install(context, s.file) }) { Text("Install") }
                else -> TextButton(onClick = { scope.launch { updater.download(release); (updater.state.value as? UpdateState.ReadyToInstall)?.let { updater.install(context, it.file) } } }) { Text("Download and install") }
            }
        },
        dismissButton = { if (s !is UpdateState.Downloading) TextButton(onClick = { updater.dismissFailure(); onDismiss() }) { Text(if (release != null) "Later" else "Close") } },
    )
}
