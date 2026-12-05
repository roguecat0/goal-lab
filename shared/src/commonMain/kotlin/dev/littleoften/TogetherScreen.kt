package dev.littleoften

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Shared goals with a leaderboard of everyone on the server. [message] shows a snackbar with an optional
 * action (used for Undo).
 */
@Composable fun TogetherScreen(
    repository: JournalRepository,
    account: Account,
    haptics: Boolean,
    message: (text: String, action: String?, onAction: (suspend () -> Unit)?) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    var period by rememberSaveable { mutableStateOf("month") }
    var overview by remember { mutableStateOf<SharedOverview?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    suspend fun load() {
        try { overview = repository.sharedOverview(period); error = null }
        catch (e: Exception) { if (e is CancellationException) throw e; error = e.message ?: "The leaderboard couldn't be loaded." }
    }
    // Load on open, when the period changes, and whenever the app comes back to the foreground.
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(period, account, reload) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { load() } }
    fun act(block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true
            try { block() } catch (e: Exception) { if (e is CancellationException) throw e; message(e.message?.takeIf { it.length < 180 } ?: "That didn't work. Try again.", null, null) }
            finally { busy = false }
        }
    }
    PageColumn {
        Space(16)
        val goal = overview?.goals?.firstOrNull()
        when {
            goal != null -> {
                Heading(goal.title, size = 32); Space(10)
                Muted(goal.description, size = 15)
                Space(24)
                TodayCard(goal, busy) {
                    act {
                        val logged = repository.logShared(goal.id)
                        if (haptics) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        load()
                        message("Nice! +${goal.pointsPerLog} · ${logged.today} of ${goal.maxPerDay} today", "Undo") {
                            repository.undoShared(goal.id, logged.id); reload++
                        }
                    }
                }
                Space(32)
                Heading("Leaderboard", size = 24); Space(12)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf("month" to "This month", "all" to "All time").forEachIndexed { i, (id, label) ->
                        SegmentedButton(selected = period == id, onClick = { period = id }, shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(label) }
                    }
                }
                Space(12)
                Leaderboard(goal.leaderboard)
                Space(12)
                Muted("${goal.pointsPerLog} point per ${goal.unit}, up to ${goal.maxPerDay} a day. Everyone with an account on this server is listed.", size = 12)
            }
            error != null -> {
                Heading("Together", size = 32); Space(12)
                Muted(error!!, size = 15); Space(16)
                OutlinedButton(onClick = { reload++ }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Try again") }
            }
            else -> Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
    }
}

@Composable private fun TodayCard(goal: SharedGoal, busy: Boolean, onLog: () -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Today", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Row(Modifier.semantics { contentDescription = "${goal.today} of ${goal.maxPerDay} today" }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(goal.maxPerDay) { i ->
                        Box(Modifier.size(12.dp).clip(CircleShape).background(if (i < goal.today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant))
                    }
                }
            }
            Space(16)
            val full = goal.today >= goal.maxPerDay
            PrimaryButton(if (full) "Done for today" else "${goal.action} · +${goal.pointsPerLog}", onLog, enabled = !busy && !full, icon = if (full) Icons.Outlined.Check else Icons.Outlined.Forum)
            if (full) { Space(8); Muted("That's ${goal.maxPerDay} today, the daily maximum. Come back tomorrow!", size = 13) }
        }
    }
}

@Composable private fun Leaderboard(rows: List<LeaderboardRow>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        var rank = 0
        rows.forEachIndexed { i, row ->
            if (i == 0 || row.points != rows[i - 1].points) rank = i + 1 // ties share a rank
            val highlight = row.isMe
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(if (highlight) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                    .heightIn(min = 52.dp).padding(horizontal = 12.dp)
                    .semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(32.dp).clip(CircleShape).background(if (rank <= 3 && row.points > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                    Text("$rank", color = if (rank <= 3 && row.points > 0) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                }
                Text(if (highlight) "${row.username} (you)" else row.username, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal)
                Text(pointText(row.points), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
