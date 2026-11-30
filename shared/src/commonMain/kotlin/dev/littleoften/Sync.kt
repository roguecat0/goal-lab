package dev.littleoften

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** Wire format shared with the sync server (see server/sync/app.py). */
@Serializable data class RemoteJournal(val revision: Long = 0, val data: JsonElement? = null)
@Serializable data class PushRequest(val baseRevision: Long, val data: JsonElement)
@Serializable data class PushResult(val revision: Long)

/**
 * Three-way merge of the journal.
 *
 * [base] is the last version both sides agreed on (null when this device has never synced, in which
 * case the merge is a union and nothing is treated as deleted). Changes on either side relative to
 * [base] are kept; when both sides changed the same field, [local] wins. Entries are merged by id,
 * so actions logged on different devices are all kept and removals propagate.
 */
fun mergeJournals(base: JournalData?, local: JournalData, remote: JournalData, today: Long): JournalData {
    val baseRuns = base?.runs?.associateBy { it.id } ?: emptyMap()
    val localRuns = local.runs.associateBy { it.id }
    val remoteRuns = remote.runs.associateBy { it.id }
    val order = (local.runs.map { it.id } + remote.runs.map { it.id }).distinct()
    val runs = order.mapNotNull { id ->
        val b = baseRuns[id]; val l = localRuns[id]; val r = remoteRuns[id]
        when {
            l != null && r != null -> mergeRun(b, l, r)
            l != null -> if (b != null && b == l) null else l   // remote deleted it; keep only if edited locally
            r != null -> if (b != null && b == r) null else r   // local deleted it; keep only if edited remotely
            else -> null
        }
    }.let { resolveActive(it, remote, today) }
    val prefs = Preferences(
        appearance = pick(base?.preferences?.appearance, local.preferences.appearance, remote.preferences.appearance),
        mondayFirst = pick(base?.preferences?.mondayFirst, local.preferences.mondayFirst, remote.preferences.mondayFirst),
        haptics = pick(base?.preferences?.haptics, local.preferences.haptics, remote.preferences.haptics),
    )
    val onboarded = runs.isNotEmpty() || (if (base == null) local.onboarded || remote.onboarded else pick(base.onboarded, local.onboarded, remote.onboarded))
    return JournalData(onboarded = onboarded, runs = runs, preferences = prefs).validated(today)
}

private fun <T> pick(base: T?, local: T, remote: T): T = if (local != base) local else remote

private fun mergeRun(b: GoalRun?, l: GoalRun, r: GoalRun): GoalRun {
    if (l == r) return l
    val baseEntries = b?.entries?.associateBy { it.id } ?: emptyMap()
    val localEntries = l.entries.associateBy { it.id }
    val remoteEntries = r.entries.associateBy { it.id }
    val entries = (l.entries.map { it.id } + r.entries.map { it.id }).distinct().mapNotNull { id ->
        val be = baseEntries[id]; val le = localEntries[id]; val re = remoteEntries[id]
        when {
            le != null && re != null -> if (le != be) le else re
            le != null -> if (be != null && be == le) null else le
            re != null -> if (be != null && be == re) null else re
            else -> null
        }
    }
    val closed = when {
        l.closed != null && r.closed != null -> minOf(l.closed, r.closed)
        else -> pick(b?.closed, l.closed, r.closed)
    }
    val merged = GoalRun(
        id = l.id,
        title = pick(b?.title, l.title, r.title),
        target = pick(b?.target, l.target, r.target),
        start = pick(b?.start, l.start, r.start),
        end = pick(b?.end, l.end, r.end),
        tasks = pick(b?.tasks, l.tasks, r.tasks),
        entries = entries,
        closed = closed,
    )
    return runCatching { merged.validated() }.getOrElse {
        // Scoring/dates were changed on one device while entries were logged on another.
        // Keep the configuration and every entry that still fits it.
        val fitted = merged.copy(entries = entries.filter { e -> merged.tasks.any { it.id == e.taskId } && e.day in merged.start..merged.lastDay })
        runCatching { fitted.validated() }.getOrElse { r }
    }
}

/** Two devices may each have started a run offline. Keep the remote's active run; end the others today. */
private fun resolveActive(runs: List<GoalRun>, remote: JournalData, today: Long): List<GoalRun> {
    val active = runs.filter { !it.ended(today) }
    if (active.size <= 1) return runs
    val keep = remote.active(today)?.id?.takeIf { id -> active.any { it.id == id } } ?: active.first().id
    return runs.map { if (!it.ended(today) && it.id != keep) it.copy(closed = today.coerceIn(it.start, it.end)) else it }
}
