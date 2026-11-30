package dev.littleoften

import kotlin.test.*

class SyncTest {
    private val today = 110L
    private val read = TaskRule("read", "Read", 2, 1)
    private fun entry(id: String, day: Long = 105, note: String = "") = LogEntry(id, "read", day, id.hashCode().toLong(), 0, note)
    private fun run(id: String = "run", entries: List<LogEntry> = emptyList(), title: String = "Make time", closed: Long? = null) =
        GoalRun(id, title, 40, 100, 129, listOf(read), entries, closed)
    private fun journal(vararg runs: GoalRun, prefs: Preferences = Preferences()) = JournalData(onboarded = true, runs = runs.toList(), preferences = prefs)

    @Test fun entriesLoggedOnBothDevicesAreKept() {
        val base = journal(run(entries = listOf(entry("a"))))
        val local = journal(run(entries = listOf(entry("a"), entry("b"))))
        val remote = journal(run(entries = listOf(entry("a"), entry("c"))))
        assertEquals(setOf("a", "b", "c"), mergeJournals(base, local, remote, today).runs.single().entries.map { it.id }.toSet())
    }
    @Test fun removalsPropagateBothWays() {
        val base = journal(run(entries = listOf(entry("a"), entry("b"))))
        val local = journal(run(entries = listOf(entry("b"))))
        val remote = journal(run(entries = listOf(entry("a"))))
        assertEquals(emptyList(), mergeJournals(base, local, remote, today).runs.single().entries)
    }
    @Test fun firstSyncIsAUnionWithoutDeletes() {
        val local = journal(run(entries = listOf(entry("a"))))
        val remote = journal(run(entries = listOf(entry("b"))))
        assertEquals(2, mergeJournals(null, local, remote, today).runs.single().entries.size)
    }
    @Test fun deletedRunStaysDeletedUnlessEditedElsewhere() {
        val base = journal(run("old", closed = 105), run())
        assertEquals(listOf("run"), mergeJournals(base, journal(run()), base, today).runs.map { it.id })
        val editedRemotely = journal(run("old", title = "Renamed", closed = 105), run())
        assertEquals(setOf("old", "run"), mergeJournals(base, journal(run()), editedRemotely, today).runs.map { it.id }.toSet())
    }
    @Test fun fieldEditsMergeAndLocalWinsTies() {
        val base = journal(run(entries = listOf(entry("a"))), prefs = Preferences())
        val local = journal(run(title = "Local", entries = listOf(entry("a", note = "mine"))), prefs = Preferences(haptics = false))
        val remote = journal(run(title = "Remote", entries = listOf(entry("a", note = "theirs"))), prefs = Preferences(appearance = "dark"))
        val merged = mergeJournals(base, local, remote, today)
        assertEquals("Local", merged.runs.single().title)
        assertEquals("mine", merged.runs.single().entries.single().note)
        assertEquals(Preferences(appearance = "dark", haptics = false), merged.preferences)
    }
    @Test fun twoRunsStartedOfflineLeaveOneActive() {
        val base = journal()
        val merged = mergeJournals(base, journal(run("mine")), journal(run("theirs")), today)
        assertEquals("theirs", merged.active(today)?.id)
        assertEquals(today, merged.runs.first { it.id == "mine" }.closed)
    }
    @Test fun endingARunOnBothDevicesUsesEarliestEnd() {
        val base = journal(run())
        assertEquals(103L, mergeJournals(base, journal(run(closed = 107)), journal(run(closed = 103)), today).runs.single().closed)
    }
    @Test fun localResetClearsJournal() {
        val base = journal(run(entries = listOf(entry("a"))))
        val merged = mergeJournals(base, JournalData(), base, today)
        assertTrue(merged.runs.isEmpty()); assertFalse(merged.onboarded)
    }
}
