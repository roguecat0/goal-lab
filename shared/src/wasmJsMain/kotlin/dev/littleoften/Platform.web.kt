package dev.littleoften

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.text.font.FontFamily
import littleoften.shared.generated.resources.Res
import littleoften.shared.generated.resources.noto_serif_regular
import org.jetbrains.compose.resources.Font
import kotlinx.browser.localStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.await
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlin.js.Promise

/** Set by main() when the page runs against the in-browser demo server instead of a real one. */
internal var demoServer: DemoServer? = null

/** [KeyValueStore] in the browser's localStorage, as one JSON object under [name]. */
class LocalStorageStore(private val name: String) : KeyValueStore {
    private val serializer = MapSerializer(String.serializer(), String.serializer())
    private val state = MutableStateFlow(load())
    private val mutex = Mutex()
    override val data: Flow<Map<String, String>> = state
    private fun load(): Map<String, String> =
        runCatching { localStorage.getItem(name)?.let { JournalJson.decodeFromString(serializer, it) } }.getOrNull() ?: emptyMap()
    override suspend fun edit(block: (MutableMap<String, String>) -> Unit) = mutex.withLock {
        val next = state.value.toMutableMap().also(block).toMap()
        // Storage can be unavailable (private mode, quota); the session then lasts until the page is closed.
        runCatching { localStorage.setItem(name, JournalJson.encodeToString(serializer, next)) }
        state.value = next
    }
}

private fun jsFetch(method: String, url: String, token: String?, body: String?): Promise<JsAny> = js("""
    (function () {
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 10000);
    return fetch(url, {
        signal: controller.signal,
        method: method, redirect: 'manual', cache: 'no-store',
        headers: Object.assign({ 'Accept': 'application/json' },
            token != null ? { 'Authorization': 'Bearer ' + token } : {},
            body != null ? { 'Content-Type': 'application/json' } : {}),
        body: body != null ? body : undefined
    }).then(function (r) { return r.text().then(function (t) { return { status: r.status, body: t }; }); })
        .finally(() => clearTimeout(timeout));
    })()
""")
private fun responseStatus(response: JsAny): Int = js("response.status")
private fun responseBody(response: JsAny): String = js("response.body")

internal actual suspend fun httpRequest(method: String, url: String, token: String?, body: String?): Pair<Int, String> {
    demoServer?.let { return it.handle(method, url, token, body ?: if (method == "POST") "" else null) }
    val response = try {
        jsFetch(method, url, token, body ?: if (method == "POST") "" else null).await<JsAny>()
    } catch (e: Throwable) {
        if (e is CancellationException) throw e
        // Also what a browser reports when the server doesn't allow this page's origin (CORS).
        throw SyncException("Couldn’t reach the server. Check your connection and try again.")
    }
    return responseStatus(response) to responseBody(response)
}

private const val DAY_MS = 86_400_000.0
private fun intl(millis: Double, options: String): String = js("new Intl.DateTimeFormat(undefined, JSON.parse(options)).format(new Date(millis))")
private fun oneDecimal(value: Double): String = js("value.toLocaleString(undefined, { minimumFractionDigits: 1, maximumFractionDigits: 1, useGrouping: false })")
// Epoch days are formatted in UTC so the date never shifts with the browser's time zone.
actual fun shortDate(day: Long): String = intl(day * DAY_MS, """{"month":"short","day":"numeric","timeZone":"UTC"}""")
actual fun fullDate(day: Long): String = intl(day * DAY_MS, """{"dateStyle":"medium","timeZone":"UTC"}""")
actual fun monthName(day: Long): String = intl(day * DAY_MS, """{"month":"long","timeZone":"UTC"}""")
actual fun dateTime(millis: Long): String = intl(millis.toDouble(), """{"month":"short","day":"numeric","hour":"2-digit","minute":"2-digit","hourCycle":"h23"}""")
actual fun clockTime(millis: Long): String = intl(millis.toDouble(), """{"timeStyle":"short"}""")
actual fun decimal(value: Double): String = oneDecimal(value)

private fun setThemeColor(color: String): Unit = js("""{
    var meta = document.querySelector('meta[name="theme-color"]');
    if (meta) meta.setAttribute('content', color);
    document.documentElement.style.colorScheme = color === '#141C18' ? 'dark' : 'light';
    document.body.style.background = color;
}""")
/** The browser's own UI (address bar on mobile, page background) follows the app's appearance. */
@Composable actual fun SystemBars(dark: Boolean) { SideEffect { setThemeColor(if (dark) "#141C18" else "#F2F5F1") } }

@Composable actual fun serifFamily(): FontFamily = FontFamily(Font(Res.font.noto_serif_regular))
