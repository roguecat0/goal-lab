package dev.littleoften

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Today's local date as days since 1970-01-01. */
@OptIn(ExperimentalTime::class)
fun todayDay(): Long = Clock.System.todayIn(TimeZone.currentSystemDefault()).toEpochDays()
@OptIn(ExperimentalUuidApi::class)
fun newId(): String = Uuid.random().toString()
@OptIn(ExperimentalTime::class)
fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()
fun dayDate(day: Long): LocalDate = LocalDate.fromEpochDays(day)

/**
 * The app's key-value storage: DataStore on Android, localStorage on the web.
 * Values are strings; [edit] applies its changes atomically.
 */
interface KeyValueStore {
    val data: Flow<Map<String, String>>
    suspend fun edit(block: (MutableMap<String, String>) -> Unit)
}

/** In-app updates where the platform has them (the Android APK updater). */
interface AppUpdates {
    val currentVersion: String
    /** One line for Settings, or null to leave the row out. */
    val summary: StateFlow<String?>
    /** Checks for a newer version at most once a day; returns its version when this call found one. */
    suspend fun checkOnLaunch(): String?
    @Composable fun Dialog(onDismiss: () -> Unit)
}

/** Makes one HTTP request; returns (status, body). Throws [SyncException] when the server can't be reached. */
internal expect suspend fun httpRequest(method: String, url: String, token: String?, body: String?): Pair<Int, String>

// Locale-aware formatting, as each platform does it.
/** e.g. "Mar 4" */
expect fun shortDate(day: Long): String
/** e.g. "Mar 4, 2026" */
expect fun fullDate(day: Long): String
/** The full month name of [day], e.g. "March". */
expect fun monthName(day: Long): String
/** e.g. "Mar 4, 14:05" */
expect fun dateTime(millis: Long): String
/** e.g. "14:05" */
expect fun clockTime(millis: Long): String
/** One decimal place, e.g. "2.5". */
expect fun decimal(value: Double): String

/** The serif face for headings: the system serif on Android, a bundled Noto Serif on the web (which has no system fonts). */
@Composable expect fun serifFamily(): androidx.compose.ui.text.font.FontFamily

/** Light or dark system bar icons, where the platform has them. */
@Composable expect fun SystemBars(dark: Boolean)
