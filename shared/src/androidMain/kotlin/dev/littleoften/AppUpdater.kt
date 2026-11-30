package dev.littleoften

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A newer version published as a GitHub release with a `little-often.apk` asset. */
data class AppRelease(val version: String, val notes: String, val apkUrl: String, val size: Long)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: AppRelease) : UpdateState
    data class Downloading(val release: AppRelease, val progress: Float?) : UpdateState
    data class ReadyToInstall(val release: AppRelease, val file: File) : UpdateState
    data class Failed(val message: String, val release: AppRelease? = null) : UpdateState
}

@Serializable private data class GitHubRelease(
    @SerialName("tag_name") val tag: String,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAsset> = emptyList(),
)
@Serializable private data class GitHubAsset(val name: String, val size: Long = 0, @SerialName("browser_download_url") val url: String)

/**
 * Checks [repo]'s latest GitHub release and installs it through Android's package installer.
 * The installer only accepts an update signed with the same key as the installed app.
 */
class AppUpdater(context: Context, val currentVersion: String, private val currentVersionCode: Long, private val repo: String?) {
    private val context = context.applicationContext
    private val prefs = this.context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state
    val enabled: Boolean get() = !repo.isNullOrBlank()

    init {
        // A newer release found earlier stays offered (e.g. in Settings) until it's installed.
        val version = prefs.getString("release_version", null)
        val url = prefs.getString("release_url", null)
        if (enabled && version != null && url != null && compareVersions(version, currentVersion) > 0)
            _state.value = UpdateState.Available(AppRelease(version, prefs.getString("release_notes", "").orEmpty(), url, prefs.getLong("release_size", 0)))
    }

    private fun remember(release: AppRelease?) {
        prefs.edit().apply {
            if (release == null) listOf("release_version", "release_notes", "release_url", "release_size").forEach(::remove)
            else putString("release_version", release.version).putString("release_notes", release.notes).putString("release_url", release.apkUrl).putLong("release_size", release.size)
        }.apply()
    }

    /**
     * Asks GitHub for the latest release, at most once a day unless [force]. Returns a newer release only when
     * this call actually checked, so the launch reminder appears at most once a day.
     */
    suspend fun check(force: Boolean = false): AppRelease? = mutex.withLock {
        if (!enabled) return null
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.ReadyToInstall) return null
        val last = prefs.getLong("last_check", 0)
        if (!force && System.currentTimeMillis() - last < 24 * 60 * 60 * 1000L) return null
        val known = _state.value
        _state.value = UpdateState.Checking
        return withContext(Dispatchers.IO) {
            try {
                val (code, body) = get("https://api.github.com/repos/$repo/releases/latest")
                if (code == 404) { remember(null); _state.value = UpdateState.UpToDate; return@withContext null }
                if (code != 200) throw IOException("GitHub answered $code")
                val latest = JournalJson.decodeFromString<GitHubRelease>(body)
                prefs.edit().putLong("last_check", System.currentTimeMillis()).apply()
                val version = latest.tag.trim().removePrefix("v")
                val apk = latest.assets.firstOrNull { it.name == "little-often.apk" }
                if (latest.draft || latest.prerelease || apk == null || compareVersions(version, currentVersion) <= 0) {
                    remember(null); _state.value = UpdateState.UpToDate; null
                } else {
                    AppRelease(version, latest.body.orEmpty().trim(), apk.url, apk.size).also { remember(it); _state.value = UpdateState.Available(it) }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                // Keep offering an update found earlier; otherwise report the failed check.
                _state.value = known as? UpdateState.Available ?: UpdateState.Failed("Couldn't check for updates. Check your connection and try again.")
                null
            }
        }
    }

    /** Whether the person has allowed this app to install updates (Settings › Install unknown apps). */
    fun canInstall(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    /** Opens the system screen where the person allows this app to install updates. */
    fun openInstallPermission(from: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        from.startActivity(if (from is android.app.Activity) intent else intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Downloads [release] and checks that it is a newer Little Often before offering it for installation. */
    suspend fun download(release: AppRelease) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
            val file = File(dir, "little-often-${release.version}.apk")
            try {
                _state.value = UpdateState.Downloading(release, null)
                val connection = URL(release.apkUrl).openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 15_000; connection.readTimeout = 60_000
                    connection.setRequestProperty("User-Agent", "LittleOften/$currentVersion")
                    if (connection.responseCode != 200) throw IOException("Download failed (${connection.responseCode})")
                    val total = connection.contentLengthLong.takeIf { it > 0 } ?: release.size.takeIf { it > 0 }
                    require((total ?: 0) <= 200_000_000) { "This update is unexpectedly large." }
                    connection.inputStream.use { input -> file.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024); var done = 0L; var lastShown = -1
                        while (true) {
                            val n = input.read(buffer); if (n < 0) break
                            output.write(buffer, 0, n); done += n
                            require(done <= 200_000_000) { "This update is unexpectedly large." }
                            val percent = total?.let { (done * 100 / it).toInt() } ?: -1
                            if (percent != lastShown) { lastShown = percent; _state.value = UpdateState.Downloading(release, total?.let { done.toFloat() / it }) }
                        }
                    } }
                } finally { connection.disconnect() }
                @Suppress("DEPRECATION")
                val info = context.packageManager.getPackageArchiveInfo(file.path, 0)
                    ?: throw IOException("The downloaded file isn't a valid app.")
                require(info.packageName == context.packageName) { "The downloaded file isn't Little Often." }
                val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
                require(code > currentVersionCode) { "The downloaded version isn't newer than this one." }
                _state.value = UpdateState.ReadyToInstall(release, file)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) { file.delete(); throw e }
                file.delete()
                val message = if (e is IllegalArgumentException) e.message ?: "The update couldn't be verified." else "The download didn't finish. Check your connection and try again."
                _state.value = UpdateState.Failed(message, release)
            }
        }
    }

    /** Hands the downloaded APK to Android's installer, which asks the person to confirm the update. */
    fun install(from: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (from !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { from.startActivity(intent) } catch (e: ActivityNotFoundException) {
            _state.value = UpdateState.Failed("This phone has no app installer available.")
        }
    }

    fun dismissFailure() { if (_state.value is UpdateState.Failed) _state.value = UpdateState.Idle }

    private fun get(url: String): Pair<Int, String> {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000; connection.readTimeout = 30_000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "LittleOften/$currentVersion")
            val code = connection.responseCode
            return code to ((if (code < 400) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() } ?: "")
        } finally { connection.disconnect() }
    }
}
