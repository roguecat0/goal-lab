@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package dev.littleoften

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * The shared goal shown in the original Progress design: this month is a "run" whose entries are your logged
 * conversations, measured against the goal's monthly target.
 */
fun sharedRun(h: SharedHistory): GoalRun {
    val goal = h.goal
    val days = (h.monthEnd - h.monthStart + 1).toInt()
    return GoalRun(
        id = "shared-${goal.id}", title = goal.title,
        target = goal.monthlyTarget.takeIf { it > 0 } ?: (days * goal.pointsPerLog),
        start = h.monthStart, end = h.monthEnd,
        tasks = listOf(TaskRule(goal.id, goal.title, first = goal.pointsPerLog, repeat = goal.pointsPerLog)),
        entries = h.entries.mapIndexed { i, e -> LogEntry(e.id, goal.id, e.day, i + 1L, e.createdAt) },
    )
}

@Composable internal fun SharedProgressScreen(
    shared: SharedData,
    preferences: Preferences,
    message: (text: String, action: String?, onAction: (suspend () -> Unit)?) -> Unit,
) {
    val query = shared.history(todayDay())
    val history = query.value
    shared.observe(query)
    val error = query.error
    var selectedDay by remember { mutableStateOf<Long?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    fun act(block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true
            try { block() } catch (e: Exception) { if (e is CancellationException) throw e; message(e.message?.takeIf { it.length < 180 } ?: "That didn't work. Try again.", null, null) }
            finally { busy = false }
        }
    }
    val h = history
    if (h == null) {
        PageColumn {
            Space(32)
            if (error != null) {
                Heading("Your progress", size = 30); Space(12); Muted(error, size = 15); Space(16)
                OutlinedButton(onClick = { scope.launch { query.refresh() } }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Try again") }
            } else Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
        return
    }
    val run = sharedRun(h)
    val goal = h.goal
    val todayCount = run.entries.count { it.day == h.today }
    fun log() = act {
        val logged = shared.logShared(goal.id)
        if (preferences.haptics) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        message("Entry saved · +${pointText(goal.pointsPerLog)}", "Undo") { shared.undoShared(goal.id, logged.id) }
    }
    Column(Modifier.fillMaxSize()) {
        if (error != null) {
            Muted(error)
            TextButton(onClick = { scope.launch { query.refresh() } }) { Text("Retry") }
        }
        Box(Modifier.weight(1f)) {
            ProgressScreen(run, h.today, preferences, note = "Every conversation this month counts toward your ${run.target} point target and the leaderboard. A new month starts fresh.") { selectedDay = it }
        }
        // The log button bar from the original Progress page.
        Surface(color = MaterialTheme.colorScheme.background) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
                val full = !goal.unlimited && todayCount >= goal.maxPerDay
                PrimaryButton(if (full) "Done for today" else "${goal.title} · +${goal.pointsPerLog} pts", ::log, enabled = !busy && !full, icon = Icons.Outlined.Add)
            }
        }
    }
    selectedDay?.let { day ->
        SharedDaySheet(run, day, h.today, goal, busy, onDismiss = { selectedDay = null }, onAdd = { selectedDay = null; log() },
            onRemove = { entry -> selectedDay = null; act { shared.undoShared(goal.id, entry.id); message("Entry removed. Daily points updated.", null, null) } })
    }
}

/** The original day sheet: a day's entries with their times; remove one, or add one today. */
@Composable private fun SharedDaySheet(run: GoalRun, day: Long, today: Long, goal: SharedGoal, busy: Boolean, onDismiss: () -> Unit, onAdd: () -> Unit, onRemove: (LogEntry) -> Unit) {
    val entries = run.entries.filter { it.day == day }.sortedByDescending { it.order }
    val task = run.tasks.first()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
            Heading(if (day == today) "Today, a little at a time." else fullDate(day), size = 28)
            Space(8); Muted("${pointText(run.dayPoints(day))} · ${entries.size} ${if (entries.size == 1) "entry" else "entries"}")
            Space(24)
            if (entries.isEmpty()) { Muted("No entries on this day."); Space(24) }
            entries.forEach { entry ->
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.padding(bottom = 12.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(task.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f)); Spacer(Modifier.width(12.dp))
                            Text("+${run.pointsFor(entry)} pts", color = MaterialTheme.colorScheme.primary)
                        }
                        Space(6)
                        Muted("Logged ${dateTime(entry.createdAt)}", size = 12)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            IconButton(onClick = { onRemove(entry) }, enabled = !busy) { Icon(Icons.Outlined.DeleteOutline, "Remove ${task.name} entry") }
                        }
                    }
                }
            }
            if (day == today && (goal.unlimited || entries.size < goal.maxPerDay)) { Space(12); PrimaryButton("Add an entry", onAdd, enabled = !busy, icon = Icons.Outlined.Add) }
        }
    }
}
