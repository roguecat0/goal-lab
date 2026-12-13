package dev.littleoften

import kotlinx.coroutines.*
import kotlin.test.*

class SharedQueryTest {
    @Test fun tabsSharePendingAndFreshReads() = runBlocking {
        var calls = 0
        val response = CompletableDeferred<Int>()
        val query = SharedQuery(this) { calls++; response.await() }
        val firstTab = launch { query.refresh() }
        yield()
        val secondTab = async { query.refresh().getOrThrow() }
        firstTab.cancelAndJoin()
        response.complete(4)
        assertEquals(4, secondTab.await())
        assertEquals(4, query.refresh().getOrThrow())
        assertEquals(1, calls)
    }

    @Test fun failedRefreshKeepsCachedPointsAndAllowsRetry() = runBlocking {
        var time = 0L
        var calls = 0
        val query = SharedQuery(this, { time }) {
            if (++calls == 2) throw SyncException("Offline")
            calls
        }
        query.refresh()
        time += 16_000
        assertTrue(query.refresh().isFailure)
        assertEquals(1, query.value)
        assertEquals("Offline", query.error)
        assertEquals(3, query.refresh().getOrThrow())
        assertNull(query.error)
    }

    @Test fun pointEditSupersedesAnOlderResponse() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val query = SharedQuery(this) {
            if (++calls == 1) {
                started.complete(Unit)
                withContext(NonCancellable) { release.await() }
                1
            } else 2
        }
        val old = launch { query.refresh() }
        started.await()
        query.invalidate()
        assertEquals(2, query.refresh().getOrThrow())
        release.complete(Unit)
        old.join()
        assertEquals(2, query.value)
        assertFalse(query.loading)
    }
}
