package dev.littleoften

import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus

/**
 * A stand-in for server/sync/app.py that runs inside the page, for trying the web app without a server.
 * It answers the same endpoints with the same shapes, keeps its data in [store] (this browser only),
 * and starts with a few made-up people on the leaderboard. Any username and password of 8+ characters works.
 */
internal class DemoServer(private val store: KeyValueStore) {
    companion object { const val URL = "https://demo.little-often.local" }

    @Serializable private data class Entry(val id: String, val user: String, val day: Long, val createdAt: Long)
    @Serializable private data class Journal(val revision: Long = 0, val data: JsonElement? = null)
    @Serializable private data class State(
        val users: Map<String, String> = emptyMap(),
        val sessions: Map<String, String> = emptyMap(),
        val journals: Map<String, Journal> = emptyMap(),
        val entries: List<Entry> = emptyList(),
    )
    @Serializable private data class Credentials(val username: String = "", val password: String = "")
    @Serializable private data class Session(val username: String, val token: String)
    @Serializable private data class Error(val error: String)

    // The goal as defined in SHARED_GOALS on the real server.
    private val goal = SharedGoal(
        id = "talk-to-someone", title = "Talked with a stranger",
        description = "Start a conversation with someone you don't know: a neighbour, a shop assistant, someone at the bus stop.",
        action = "I talked with a stranger", unit = "conversation", monthlyTarget = 30, pointsPerLog = 1, maxPerDay = 3,
    )
    private val usernamePattern = Regex("[a-z0-9._-]{3,32}")
    private var state: State? = null

    private suspend fun load(): State = state ?: (
        store.data.first()["state"]?.let { runCatching { JournalJson.decodeFromString<State>(it) }.getOrNull() } ?: seeded()
    ).also { state = it }
    private suspend fun save(next: State) { state = next; store.edit { it["state"] = JournalJson.encodeToString(next) } }

    /** Made-up people with entries spread over this month and the last, so the leaderboard isn't empty. */
    private fun seeded(): State {
        val today = todayDay()
        val people = listOf("maya" to 0.8, "jonas" to 0.55, "sofie" to 0.4, "ali" to 0.25, "lotte" to 0.1)
        var seed = 7L
        fun random(): Double { seed = (seed * 6364136223846793005L + 1442695040888963407L); return ((seed ushr 33) % 1000) / 1000.0 }
        val entries = buildList {
            for ((name, chance) in people) for (day in (today - 45)..today) {
                if (random() < chance) repeat(1 + (random() * 2.5).toInt().coerceAtMost(2)) {
                    add(Entry(newId(), name, day, (day * 86_400 + 9 * 3600 + (random() * 40_000).toLong()) * 1000))
                }
            }
        }
        return State(users = people.associate { it.first to "" }, entries = entries)
    }

    suspend fun handle(method: String, url: String, token: String?, body: String?): Pair<Int, String> {
        val path = url.removePrefix(URL).substringBefore('?')
        val query = url.substringAfter('?', "").split('&').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
        val parts = path.trim('/').split('/')
        val s = load()
        fun error(code: Int, message: String) = code to JournalJson.encodeToString(Error(message))
        fun user(): String? = token?.let { s.sessions[it] }

        if (method == "POST" && (path == "/v1/login" || path == "/v1/signup")) {
            val credentials = body?.let { runCatching { JournalJson.decodeFromString<Credentials>(it) }.getOrNull() } ?: return error(400, "Enter a username and password.")
            val name = credentials.username
            if (path == "/v1/signup") {
                if (!usernamePattern.matches(name)) return error(400, "Usernames are 3–32 characters: letters, numbers, dots, dashes or underscores.")
                if (credentials.password.length !in 8..200) return error(400, "Use a password of at least 8 characters.")
                if (name in s.users) return error(409, "That username is taken.")
            } else {
                val known = s.users[name]
                // Demo convenience: logging in with an unknown name creates it.
                if (known != null && known != credentials.password || credentials.password.length < 8) return error(401, "Wrong username or password.")
            }
            val newToken = newId()
            save(s.copy(users = s.users + (name to credentials.password), sessions = s.sessions + (newToken to name)))
            return 200 to JournalJson.encodeToString(Session(name, newToken))
        }

        val me = user() ?: return error(401, "Please log in again.")
        when {
            method == "POST" && path == "/v1/logout" -> { save(s.copy(sessions = s.sessions - token!!)); return 200 to "{}" }
            method == "GET" && path == "/v1/journal" -> {
                val journal = s.journals[me] ?: Journal()
                return 200 to JournalJson.encodeToString(RemoteJournal(journal.revision, journal.data))
            }
            method == "PUT" && path == "/v1/journal" -> {
                val push = runCatching { JournalJson.decodeFromString<PushRequest>(body.orEmpty()) }.getOrNull() ?: return error(400, "expected {baseRevision, data}")
                val current = s.journals[me] ?: Journal()
                if (push.baseRevision != current.revision) return 409 to JournalJson.encodeToString(RemoteJournal(current.revision, current.data))
                val next = Journal(current.revision + 1, push.data)
                save(s.copy(journals = s.journals + (me to next)))
                return 200 to JournalJson.encodeToString(PushResult(next.revision))
            }
            parts.size >= 3 && parts[0] == "v1" && parts[1] == "shared" && parts[2] != goal.id -> return error(404, "not found")
            method == "GET" && path == "/v1/shared" -> {
                val day = query["day"]?.toLongOrNull() ?: todayDay()
                val period = if (query["period"] == "all") "all" else "month"
                val (start, end) = if (period == "month") monthRange(day) else Long.MIN_VALUE to Long.MAX_VALUE
                val counts = s.entries.filter { it.day in start..end }.groupingBy { it.user }.eachCount()
                val board = s.users.keys.map { LeaderboardRow(it, (counts[it] ?: 0) * goal.pointsPerLog, it == me) }
                    .sortedWith(compareByDescending<LeaderboardRow> { it.points }.thenBy { it.username })
                val shared = goal.copy(period = period, today = s.entries.count { it.user == me && it.day == day }, leaderboard = board)
                return 200 to JournalJson.encodeToString(SharedOverview(day, listOf(shared)))
            }
            method == "GET" && parts.size == 4 && parts[3] == "history" -> {
                val today = query["day"]?.toLongOrNull() ?: todayDay()
                val (start, end) = monthRange(query["month"]?.toLongOrNull() ?: today)
                val mine = s.entries.filter { it.user == me }
                val inMonth = mine.filter { it.day in start..end }.sortedBy { it.createdAt }
                val ranking = s.users.keys.map { u -> s.entries.count { it.user == u && it.day in start..end } }
                return 200 to JournalJson.encodeToString(SharedHistory(
                    goal = goal, today = today, monthStart = start, monthEnd = end,
                    days = inMonth.groupingBy { it.day }.eachCount().map { DayCount(it.key, it.value) },
                    entries = inMonth.map { SharedEntry(it.id, it.day, it.createdAt) },
                    monthPoints = inMonth.size * goal.pointsPerLog, rank = 1 + ranking.count { it > inMonth.size }, members = ranking.size,
                    allTimePoints = mine.size * goal.pointsPerLog, activeDays = inMonth.map { it.day }.distinct().size,
                ))
            }
            method == "POST" && parts.size == 4 && parts[3] == "entries" -> {
                val day = body?.let { runCatching { JournalJson.parseToJsonElement(it).jsonObject["day"]?.jsonPrimitive?.long }.getOrNull() }
                    ?: return error(400, "Check your phone's date and time.")
                val today = s.entries.count { it.user == me && it.day == day }
                if (today >= goal.maxPerDay) return error(409, "That's ${goal.maxPerDay} today, the daily maximum. Come back tomorrow!")
                val entry = Entry(newId(), me, day, nowMillis())
                save(s.copy(entries = s.entries + entry))
                return 200 to JournalJson.encodeToString(SharedLogged(entry.id, today + 1))
            }
            method == "DELETE" && parts.size == 5 && parts[3] == "entries" -> {
                val entry = s.entries.firstOrNull { it.id == parts[4] && it.user == me } ?: return error(404, "That entry was already removed.")
                save(s.copy(entries = s.entries - entry))
                return 200 to JournalJson.encodeToString(SharedLogged(today = s.entries.count { it.user == me && it.day == entry.day } - 1))
            }
        }
        return error(404, "not found")
    }

    private fun monthRange(day: Long): Pair<Long, Long> {
        val date = dayDate(day)
        val first = dayDate(day - (date.day - 1))
        return first.toEpochDays() to first.plus(1, DateTimeUnit.MONTH).toEpochDays() - 1
    }
}
