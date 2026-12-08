package dev.littleoften

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import kotlinx.browser.document
import kotlinx.browser.window

private fun hideLoader(): Unit = js("{ var el = document.getElementById('loading'); if (el) el.remove(); }")

/**
 * The web app. `?demo` in the address runs it against an in-browser demo server (saved in this browser only),
 * so it works without a real server. Otherwise it uses the server baked in at build time (-PsyncUrl), or asks.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    val demo = window.location.search.removePrefix("?").split('&').any { it == "demo" || it.startsWith("demo=") }
    val repository = if (demo) {
        demoServer = DemoServer(LocalStorageStore("little_often_demo_server"))
        JournalRepository(LocalStorageStore("little_often_demo"), DemoServer.URL)
    } else {
        JournalRepository(LocalStorageStore("little_often"), WebConfig.SYNC_URL.takeIf { it.isNotBlank() })
    }
    window.addEventListener("online") { repository.onNetworkAvailable() }
    ComposeViewport(document.body!!) { App(repository, if (demo) "${WebConfig.VERSION} (demo)" else WebConfig.VERSION) }
    hideLoader()
}
