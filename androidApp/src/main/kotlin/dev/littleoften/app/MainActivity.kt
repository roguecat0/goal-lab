package dev.littleoften.app
import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import dev.littleoften.App
import dev.littleoften.AppUpdater
import dev.littleoften.JournalRepository
class LittleOftenApplication : Application() {
    val journal by lazy { JournalRepository(this, BuildConfig.SYNC_URL.takeIf { it.isNotBlank() }) }
    val updater by lazy { AppUpdater(this, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong(), BuildConfig.UPDATE_REPO.takeIf { it.isNotBlank() }) }
}
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app=application as LittleOftenApplication
        setContent { App(app.journal, app.updater) }
    }
}
