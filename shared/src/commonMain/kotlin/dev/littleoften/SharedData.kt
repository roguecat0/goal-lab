package dev.littleoften

import androidx.compose.runtime.*
import kotlinx.coroutines.*

/** Confined to the signed-in UI scope, so a tab change doesn't cancel another tab's request. */
internal class SharedQuery<T : Any>(
    private val scope: CoroutineScope,
    private val clock: () -> Long = ::nowMillis,
    private val fetch: suspend () -> T,
) {
    var value by mutableStateOf<T?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    private var updated: Long? = null
    private var pending: Deferred<Result<T>>? = null

    suspend fun refresh(): Result<T> {
        val cached = value
        if (cached != null && updated?.let { clock() - it in 0L until 15_000L } == true)
            return Result.success(cached)
        pending?.takeIf { it.isActive }?.let { return it.await() }
        loading = true
        error = null
        val request = scope.async {
            try {
                val result = fetch()
                ensureActive()
                value = result
                updated = clock()
                Result.success(result)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                ensureActive()
                error = e.message ?: "Couldn’t load your points."
                Result.failure(e)
            } finally {
                if (isActive) loading = false
            }
        }
        pending = request
        return request.await()
    }

    fun invalidate() {
        pending?.cancel()
        pending = null
        updated = null
        loading = false
    }
}

internal class SharedData(private val scope: CoroutineScope, private val repository: JournalRepository) {
    private val boards = mutableMapOf<String, SharedQuery<SharedOverview>>()
    private val months = mutableMapOf<Long, SharedQuery<SharedHistory>>()
    private var goalId: String? = null
    var revision by mutableIntStateOf(0)
        private set

    fun overview(period: String) = boards.getOrPut(period) {
        SharedQuery(scope) {
            val board = repository.sharedOverview(period)
            goalId = board.goals.firstOrNull()?.id ?: throw SyncException("No shared goal is available.")
            board
        }
    }

    fun history(day: Long): SharedQuery<SharedHistory> {
        val first = day - dayDate(day).day + 1
        return months.getOrPut(first) {
            SharedQuery(scope) {
                val id = goalId ?: overview("month").refresh().getOrThrow().goals.first().id
                repository.sharedHistory(id, first)
            }
        }
    }

    fun foreground() { revision++ }

    // Finish a submitted write even if the user switches tabs before its response.
    private suspend fun edit(action: suspend () -> SharedLogged): SharedLogged = scope.async {
        try {
            runCatching { action() }
        } finally {
            // Even a lost response may have committed. Never replay a write automatically.
            boards.values.forEach { it.invalidate() }
            months.values.forEach { it.invalidate() }
            revision++
        }
    }.await().getOrThrow()

    suspend fun logShared(id: String, day: Long = todayDay()) = edit { repository.logShared(id, day) }
    suspend fun undoShared(id: String, entry: String) = edit { repository.undoShared(id, entry) }
}

@Composable
internal fun SharedData.observe(query: SharedQuery<*>) {
    LaunchedEffect(query, revision) { query.refresh() }
}
