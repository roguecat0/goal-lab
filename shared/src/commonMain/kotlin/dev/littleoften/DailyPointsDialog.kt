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
internal fun DailyPointsDialog(repository: JournalRepository, mondayFirst: Boolean, dismiss: () -> Unit) {
    var day by remember { mutableStateOf(todayDay()) }
    var history by remember { mutableStateOf<SharedHistory?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(reload) {
        error = null
        try {
            val goal = repository.sharedOverview("month").goals.firstOrNull()
                ?: error("No shared goal is available.")
            history = repository.sharedHistory(goal.id, day)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = e.message ?: "Couldn’t load your points."
        }
    }

    fun change(goalId: String, action: suspend () -> Unit) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                action()
                history = repository.sharedHistory(goalId, day)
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
                    error != null -> {
                        Text(error!!)
                        TextButton(onClick = { reload++ }) { Text("Reload points") }
                    }
                    h == null -> CircularProgressIndicator()
                    else -> {
                        val goal = h.goal
                        val run = sharedRun(h)
                        val latest = h.entries.lastOrNull { it.day == day }
                        key(h.monthStart) {
                            RunCalendar(run, h.today, mondayFirst, onDay = { if (!saving) day = it },
                                onMonth = {
                                    if (!saving) {
                                        day = it
                                        history = null
                                        reload++
                                    }
                                }, selected = day)
                        }
                        Space(12)
                        Text(fullDate(day), style = MaterialTheme.typography.titleMedium)
                        Text(pointText(run.dayPoints(day)))
                        Space(8)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(enabled = !saving && latest != null, onClick = {
                                if (latest != null) change(goal.id) { repository.undoShared(goal.id, latest.id) }
                            }) { Text("−${goal.pointsPerLog}") }
                            Button(enabled = !saving && goal.unlimited, onClick = {
                                change(goal.id) { repository.logShared(goal.id, day) }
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
