package dev.littleoften

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun DailyPointsDialog(shared: SharedData, mondayFirst: Boolean, dismiss: () -> Unit) {
    var day by remember { mutableStateOf(todayDay()) }
    val query = shared.history(day)
    shared.observe(query)
    val history = query.value
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun change(action: suspend () -> Unit) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                action()
                query.refresh()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = e.message ?: "Reload your points to check whether the change was saved."
            } finally {
                saving = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) dismiss() },
        title = { Text("Edit daily points") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val h = history
                when {
                    error != null || (query.error != null && h == null) -> {
                        Text(error ?: query.error.orEmpty())
                        TextButton(onClick = { error = null; scope.launch { query.refresh() } }) { Text("Reload points") }
                    }
                    h == null -> CircularProgressIndicator()
                    else -> {
                        query.error?.let {
                            Text(it)
                            TextButton(onClick = { scope.launch { query.refresh() } }) { Text("Retry") }
                        }
                        val goal = h.goal
                        val run = sharedRun(h)
                        val latest = h.entries.lastOrNull { it.day == day }
                        key(h.monthStart) {
                            RunCalendar(run, h.today, mondayFirst, onDay = { if (!saving) day = it },
                                onMonth = {
                                    if (!saving) {
                                        day = it
                                    }
                                }, selected = day)
                        }
                        Space(12)
                        Text(fullDate(day), style = MaterialTheme.typography.titleMedium)
                        Text(pointText(run.dayPoints(day)))
                        Space(8)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(enabled = !saving && !query.loading && query.error == null && latest != null, onClick = {
                                if (latest != null) change { shared.undoShared(goal.id, latest.id) }
                            }) { Text("−${goal.pointsPerLog}") }
                            Button(enabled = !saving && !query.loading && query.error == null && goal.unlimited, onClick = {
                                change { shared.logShared(goal.id, day) }
                            }) { Text("+${goal.pointsPerLog}") }
                        }
                        Space(8)
                        Muted(if (goal.unlimited) "Changes save immediately. Minus removes the latest entry for this day."
                            else "Update the sync server to add points here.", size = 12)
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = !saving, onClick = dismiss) { Text("Done") } },
    )
}
