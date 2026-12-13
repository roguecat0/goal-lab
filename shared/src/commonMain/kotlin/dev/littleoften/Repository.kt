package dev.littleoften

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock


data class StoreState(val data: JournalData? = null, val error: String? = null)
/** Who is logged in on this device ([account] is null when nobody is). */
data class LoginState(val account: Account?)
/**
 * [store]: where the journal and account live on this device.
 * [builtInUrl]: sync server baked in at build time (see androidApp/build.gradle.kts), offered on the login screen.
 */
class JournalRepository(private val store: KeyValueStore, val builtInUrl: String? = null) {
    private val key = "journal_v1"
    private val scope = CoroutineScope(SupervisorJob()+Dispatchers.Default)
    // Account and sync state, plus the last journal version both this device and the server agreed on.
    private val accountUrlKey = "account_url"
    private val accountUserKey = "account_user"
    private val accountTokenKey = "account_token"
    private val loginSkippedKey = "login_skipped" // from versions that allowed skipping login; cleared on login
    private val builtInUrlKey = "account_builtin_url"
    private val syncBaseKey = "sync_base_v1"
    private val syncRevisionKey = "sync_revision"
    private val syncMutex = Mutex()
    private val syncRequests = Channel<Unit>(Channel.CONFLATED)
    private val _syncStatus = MutableStateFlow<SyncStatus>(SyncStatus.Off)
    val syncStatus: StateFlow<SyncStatus> = _syncStatus
    val account: StateFlow<Account?> = store.data.map { it.readAccount() }.catch { emit(null) }.stateIn(scope, SharingStarted.Eagerly, null)
    /** Null while loading, so the UI never shows the main screen before knowing whether someone is logged in. */
    val session: StateFlow<LoginState?> = store.data.map { LoginState(it.readAccount()) }.catch { emit(LoginState(null)) }.stateIn(scope, SharingStarted.Eagerly, null)
    private val retries = MutableStateFlow(0)
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<StoreState> = retries.flatMapLatest {
        store.data.map { preferences ->
            val raw = preferences[key]
            StoreState(if (raw==null) JournalData() else JournalJson.decodeFromString<JournalData>(raw).validated(todayDay()))
        }.catch { emit(StoreState(error="Your journal could not be opened. Your saved file has not been changed. Try again or restore a backup.")) }
    }.stateIn(scope, SharingStarted.Eagerly, StoreState())
    fun retry() { retries.value++ }
    init {
        scope.launch {
            for (ignored in syncRequests) {
                delay(1_500) // let quick successive edits settle into one sync
                syncRequests.tryReceive()
                runCatching { syncNow() }
            }
        }
        scope.launch { runCatching { migrateBuiltInUrl() }; requestSync() }
    }
    /** Call when the device is back online: retries a sync that failed, e.g. after offline edits. */
    fun onNetworkAvailable() { if (syncStatus.value is SyncStatus.Failed) requestSync() }
    /** A new build with a different built-in server moves an account that was on the previous built-in server. */
    private suspend fun migrateBuiltInUrl() {
        val url = builtInUrl?.trimEnd('/')?.takeIf { it.startsWith("https://") } ?: return
        store.edit { p ->
            // Settings from the token-based version of sync are no longer used.
            listOf("sync_url", "sync_token", "sync_builtin_applied").forEach { p.remove(it) }
            val previous = p[builtInUrlKey]
            if (previous != null && previous != url && p[accountUrlKey] == previous) p[accountUrlKey] = url
            p[builtInUrlKey] = url
        }
    }
    private fun Map<String, String>.readAccount(): Account? {
        return Account(this[accountUrlKey] ?: return null, this[accountUserKey] ?: return null, this[accountTokenKey] ?: return null)
    }
    /** Schedule a sync shortly; does nothing when not logged in. */
    fun requestSync() { syncRequests.trySend(Unit) }
    fun normalizeUrl(url: String): String {
        val trimmed = url.trim().trimEnd('/')
        require(trimmed.startsWith("https://") && trimmed.length > 8) { "Use your server's https:// address." }
        return trimmed
    }
    /**
     * Logs in, or creates the account when [create]. A journal already on this device is merged into the
     * account on the first sync (nothing is deleted on either side).
     */
    suspend fun login(url: String, username: String, password: String, create: Boolean) {
        val server = normalizeUrl(url)
        require(username.isNotBlank() && password.isNotEmpty()) { "Enter a username and password." }
        val signedIn = SyncClient(server).login(username.trim(), password, create)
        syncMutex.withLock {
            store.edit {
                it[accountUrlKey] = signedIn.url; it[accountUserKey] = signedIn.username; it[accountTokenKey] = signedIn.token
                it.remove(syncBaseKey); it.remove(syncRevisionKey); it.remove(loginSkippedKey)
            }
        }
        runCatching { syncNow() } // the login itself succeeded; sync problems show in Settings
    }
    /** After the server ended this device's session: log in again as the same user, keeping sync history. */
    suspend fun relogin(password: String) {
        val current = account.value ?: error("You're not logged in.")
        val signedIn = SyncClient(current.url).login(current.username, password, false)
        syncMutex.withLock { store.edit { if (it[accountUserKey] == current.username) it[accountTokenKey] = signedIn.token } }
        syncNow()
    }
    /**
     * Syncs one last time, signs this device out, and removes the journal from this device (the account keeps it).
     * Unless [force], throws [SyncException] when the final sync fails, so unsynced changes aren't lost silently.
     */
    suspend fun logout(force: Boolean) {
        val current = account.value ?: return
        if (!force) syncNow()
        runCatching { SyncClient(current).logout() }
        clearAccount(removeJournal = true)
    }
    private suspend fun clearAccount(removeJournal: Boolean) {
        syncMutex.withLock {
            store.edit {
                it.remove(accountUrlKey); it.remove(accountUserKey); it.remove(accountTokenKey)
                it.remove(syncBaseKey); it.remove(syncRevisionKey)
                if (removeJournal) it.remove(key)
            }
            _syncStatus.value = SyncStatus.Off
        }
        retry()
    }
    // Shared goals live only on the server (they need everyone's entries), so these calls need a connection.
    private suspend fun <T> withAccount(block: suspend (SyncClient) -> T): T {
        val current = account.value ?: throw SyncException("Log in to join shared goals.")
        return try { block(SyncClient(current)) }
        catch (e: SessionExpiredException) { _syncStatus.value = SyncStatus.SessionExpired; throw e }
    }
    suspend fun sharedOverview(period: String): SharedOverview = withAccount { it.shared(todayDay(), period) }
    suspend fun sharedHistory(goalId: String, monthDay: Long): SharedHistory = withAccount { it.history(goalId, todayDay(), monthDay) }
    suspend fun logShared(goalId: String, day: Long = todayDay()): SharedLogged = withAccount { it.logShared(goalId, day) }
    suspend fun undoShared(goalId: String, entryId: String): SharedLogged = withAccount { it.undoShared(goalId, entryId) }
    /** Pull, merge, and push. Throws [SyncException] with a user-facing message on failure. */
    suspend fun syncNow(): Unit = syncMutex.withLock {
        withContext(Dispatchers.Default) {
            val prefs = store.data.first()
            val account = prefs.readAccount() ?: run { _syncStatus.value = SyncStatus.Off; return@withContext }
            _syncStatus.value = SyncStatus.Syncing
            try {
                val today = todayDay()
                val local = prefs[key]?.let { JournalJson.decodeFromString<JournalData>(it) } ?: JournalData()
                val baseRevision = prefs[syncRevisionKey]?.toLongOrNull() ?: 0L
                val client = SyncClient(account)
                var remote = client.fetch()
                repeat(5) {
                    // A server that went backwards (restored/recreated) is merged as a union, never as deletions.
                    val base = prefs[syncBaseKey]?.takeIf { remote.revision >= baseRevision }?.let { JournalJson.decodeFromString<JournalData>(it) }
                    val remoteData = remote.decoded(today)
                    val merged = when {
                        remoteData == null -> local
                        base != null && remote.revision == baseRevision -> local
                        else -> mergeJournals(base, local, remoteData, today)
                    }
                    val revision = if (merged == remoteData) remote.revision else when (val pushed = client.push(remote.revision, merged)) {
                        is SyncClient.Push.Saved -> pushed.revision
                        is SyncClient.Push.Conflict -> { remote = pushed.remote; return@repeat }
                    }
                    var changedMeanwhile = false
                    store.edit { p ->
                        if (p.readAccount() != account) return@edit // logged out or switched account meanwhile
                        val now = p[key]?.let { JournalJson.decodeFromString<JournalData>(it) } ?: JournalData()
                        val result = if (now == local) merged else runCatching { mergeJournals(local, now, merged, today) }.getOrDefault(now)
                        changedMeanwhile = result != merged
                        p[key] = JournalJson.encodeToString(result)
                        p[syncBaseKey] = JournalJson.encodeToString(merged)
                        p[syncRevisionKey] = revision.toString()
                    }
                    _syncStatus.value = SyncStatus.Synced(nowMillis())
                    if (changedMeanwhile) requestSync()
                    return@withContext
                }
                throw SyncException("Another device kept changing the journal. Try again in a moment.")
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (e is SessionExpiredException) { _syncStatus.value = SyncStatus.SessionExpired; throw e }
                val message = (e as? SyncException)?.message ?: "Your journal couldn't be synced: ${e.message ?: "unknown error"}"
                _syncStatus.value = SyncStatus.Failed(message)
                throw SyncException(message)
            }
        }
    }
    private suspend fun update(block: (JournalData)->JournalData) {
        store.edit { preferences ->
            val current = preferences[key]?.let { JournalJson.decodeFromString<JournalData>(it) } ?: JournalData()
            val next = block(current).validated(todayDay())
            preferences[key] = JournalJson.encodeToString(next)
        }
        requestSync()
    }
    suspend fun setPreferences(preferences:Preferences, previous:Preferences) = update { data ->
        val latest=data.preferences
        data.copy(preferences=latest.copy(
            appearance=if(preferences.appearance!=previous.appearance) preferences.appearance else latest.appearance,
            mondayFirst=if(preferences.mondayFirst!=previous.mondayFirst) preferences.mondayFirst else latest.mondayFirst,
            haptics=if(preferences.haptics!=previous.haptics) preferences.haptics else latest.haptics
        ))
    }
}
