package dev.littleoften

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A signed-in account on a sync server. [token] is the session token from login/sign-up. */
data class Account(val url: String, val username: String, val token: String)

sealed interface SyncStatus {
    data object Off : SyncStatus
    data object Syncing : SyncStatus
    data class Synced(val at: Long) : SyncStatus
    data class Failed(val message: String) : SyncStatus
    /** The server no longer accepts this device's session (password changed, or logged out elsewhere). */
    data object SessionExpired : SyncStatus
}

open class SyncException(message: String) : Exception(message)
class SessionExpiredException : SyncException("Your session has ended. Log in again to keep syncing.")

/** A goal everyone on the server takes part in, with its leaderboard for [period] ("month" or "all"). */
@Serializable data class SharedGoal(
    val id: String, val title: String, val description: String = "", val pointsPerLog: Int = 1, val maxPerDay: Int = 1,
    /** Button text and what one log counts, from the server so goals can be renamed without an app update. */
    val action: String = "Log it", val unit: String = "time",
    /** Points per month that the Progress page measures your pace against (0: one log per day). */
    val monthlyTarget: Int = 0,
    val period: String = "month", val today: Int = 0, val leaderboard: List<LeaderboardRow> = emptyList(),
)
@Serializable data class LeaderboardRow(val username: String, val points: Int, val isMe: Boolean = false)
@Serializable data class SharedOverview(val day: Long, val goals: List<SharedGoal>)
/** One person's progress on a shared goal for the month containing [monthStart]. */
@Serializable data class SharedHistory(
    val goal: SharedGoal, val today: Long, val monthStart: Long, val monthEnd: Long, val days: List<DayCount> = emptyList(),
    val entries: List<SharedEntry> = emptyList(),
    val monthPoints: Int = 0, val rank: Int = 1, val members: Int = 1, val allTimePoints: Int = 0,
    val activeDays: Int = 0, val streak: Int = 0, val bestStreak: Int = 0,
)
@Serializable data class DayCount(val day: Long, val count: Int)
@Serializable data class SharedEntry(val id: String, val day: Long, val createdAt: Long)
@Serializable data class SharedLogged(val id: String = "", val today: Int = 0)
@Serializable private data class SharedLog(val day: Long)

@Serializable private data class Credentials(val username: String, val password: String)
@Serializable private data class Session(val username: String, val token: String)

/** Minimal client for server/sync/app.py. Blocking; call from Dispatchers.IO. */
class SyncClient(private val url: String, private val token: String? = null) {
    constructor(account: Account) : this(account.url, account.token)

    sealed interface Push { data class Saved(val revision: Long) : Push; data class Conflict(val remote: RemoteJournal) : Push }

    /** Logs in (or creates the account when [create]) and returns the signed-in account. */
    fun login(username: String, password: String, create: Boolean): Account {
        val (code, body) = request("POST", if (create) "/v1/signup" else "/v1/login", JournalJson.encodeToString(Credentials(username, password)))
        if (code != 200) throw SyncException(serverMessage(body) ?: describe(code))
        val session = JournalJson.decodeFromString<Session>(body)
        return Account(url, session.username, session.token)
    }

    /** Revokes this device's session on the server. */
    fun logout() { request("POST", "/v1/logout", null) }

    fun shared(day: Long, period: String): SharedOverview {
        val (code, body) = request("GET", "/v1/shared?day=$day&period=$period", null)
        if (code != 200) fail(code, body)
        return JournalJson.decodeFromString(body)
    }

    fun history(goalId: String, today: Long, monthDay: Long): SharedHistory {
        val (code, body) = request("GET", "/v1/shared/$goalId/history?day=$today&month=$monthDay", null)
        if (code != 200) fail(code, body)
        return JournalJson.decodeFromString(body)
    }

    fun logShared(goalId: String, day: Long): SharedLogged {
        val (code, body) = request("POST", "/v1/shared/$goalId/entries", JournalJson.encodeToString(SharedLog(day)))
        if (code != 200) fail(code, body)
        return JournalJson.decodeFromString(body)
    }

    fun undoShared(goalId: String, entryId: String): SharedLogged {
        val (code, body) = request("DELETE", "/v1/shared/$goalId/entries/$entryId", null)
        if (code != 200) fail(code, body)
        return JournalJson.decodeFromString(body)
    }

    fun fetch(): RemoteJournal {
        val (code, body) = request("GET", "/v1/journal", null)
        if (code != 200) fail(code, body)
        return JournalJson.decodeFromString(body)
    }

    fun push(baseRevision: Long, data: JournalData): Push {
        val payload = JournalJson.encodeToString(PushRequest(baseRevision, JournalJson.encodeToJsonElement(JournalData.serializer(), data)))
        val (code, body) = request("PUT", "/v1/journal", payload)
        return when (code) {
            200 -> Push.Saved(JournalJson.decodeFromString<PushResult>(body).revision)
            409 -> Push.Conflict(JournalJson.decodeFromString(body))
            else -> fail(code, body)
        }
    }

    private fun serverMessage(body: String): String? =
        runCatching { (JournalJson.parseToJsonElement(body) as JsonObject)["error"]?.jsonPrimitive?.content }.getOrNull()?.takeIf { it.length < 200 }

    private fun fail(code: Int, body: String): Nothing {
        if (code == 401) throw SessionExpiredException()
        throw SyncException(serverMessage(body) ?: describe(code))
    }

    private fun describe(code: Int) = when (code) {
        404 -> "That address isn't a Little Often sync server."
        413 -> "Your journal is too large to sync."
        429 -> "Too many attempts. Try again in 15 minutes."
        in 500..599 -> "The sync server had a problem ($code). Try again later."
        else -> "The sync server answered unexpectedly ($code)."
    }

    private fun request(method: String, path: String, body: String?): Pair<Int, String> {
        val connection = try {
            URL(url.trimEnd('/') + path).openConnection() as HttpURLConnection
        } catch (e: Exception) { throw SyncException("Enter a valid server address.") }
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = false
            if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Accept", "application/json")
            val bytes = body?.toByteArray(Charsets.UTF_8) ?: if (method == "POST") ByteArray(0) else null
            if (bytes != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val code = connection.responseCode
            val stream = if (code < 400) connection.inputStream else connection.errorStream
            return code to (stream?.bufferedReader()?.use { it.readText() } ?: "")
        } catch (e: IOException) {
            throw SyncException("Couldn't reach the sync server. Your changes are saved on this device and will sync later.")
        } finally {
            connection.disconnect()
        }
    }
}

internal fun RemoteJournal.decoded(today: Long): JournalData? =
    (data as? JsonObject)?.let { decodeBackup(JournalJson.encodeToString(JsonObject.serializer(), it), today) }
