package dev.littleoften

import android.app.Activity
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

private val Context.journalStore by preferencesDataStore(name = "little_often")

/**
 * [KeyValueStore] on the app's DataStore. Values written by earlier versions as longs or booleans are read as
 * strings; DataStore keys match by name, so writing a string replaces them.
 */
private class DataStoreKeyValueStore(context: Context) : KeyValueStore {
    private val store = context.applicationContext.journalStore
    private fun Preferences.strings(): Map<String, String> = asMap().entries.associate { (k, v) -> k.name to v.toString() }
    override val data: Flow<Map<String, String>> = store.data.map { it.strings() }
    override suspend fun edit(block: (MutableMap<String, String>) -> Unit) {
        store.edit { p ->
            val before = p.strings()
            val after = before.toMutableMap().also(block)
            (before.keys - after.keys).forEach { p.remove(stringPreferencesKey(it)) }
            after.forEach { (k, v) -> if (before[k] != v) p[stringPreferencesKey(k)] = v }
        }
    }
}

/** The journal on this phone, syncing again whenever the network comes back. */
fun androidJournalRepository(context: Context, builtInUrl: String?): JournalRepository {
    val repository = JournalRepository(DataStoreKeyValueStore(context), builtInUrl)
    runCatching {
        context.applicationContext.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = repository.onNetworkAvailable()
        })
    }
    return repository
}

internal actual suspend fun httpRequest(method: String, url: String, token: String?, body: String?): Pair<Int, String> = withContext(Dispatchers.IO) {
    val connection = try {
        URL(url).openConnection() as HttpURLConnection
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
        code to (stream?.bufferedReader()?.use { it.readText() } ?: "")
    } catch (e: IOException) {
        throw SyncException("Couldn't reach the sync server. Your changes are saved on this device and will sync later.")
    } finally {
        connection.disconnect()
    }
}

actual fun shortDate(day: Long): String = java.time.LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()))
actual fun fullDate(day: Long): String = java.time.LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
actual fun monthName(day: Long): String = java.time.LocalDate.ofEpochDay(day).month.getDisplayName(TextStyle.FULL, Locale.getDefault())
actual fun dateTime(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MMM d, HH:mm"))
actual fun clockTime(millis: Long): String = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(millis))
actual fun decimal(value: Double): String = String.format(Locale.getDefault(), "%.1f", value)

@Composable actual fun SystemBars(dark: Boolean) {
    val context = LocalContext.current
    val view = LocalView.current
    SideEffect {
        val window = (context as? Activity)?.window
        if (window != null) WindowCompat.getInsetsController(window, view).apply { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
    }
}

@Composable actual fun serifFamily(): androidx.compose.ui.text.font.FontFamily = androidx.compose.ui.text.font.FontFamily.Serif
