package app.tinyasr.notes

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.tinyasr.notes.record.sharedSounds
import app.tinyasr.notes.ui.AppScreens
import app.tinyasr.notes.ui.NotesTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    /** The note a reminder leads to, until it is shown. */
    private val asked = MutableStateFlow<Long?>(null)

    /** The small window leads back to the captions. */
    private val askedCaptions = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) ask(intent)
        // the navigation would go wherever another app says
        intent = Intent(intent).setData(null).apply { extras?.keySet()?.filter { it.startsWith("android-support-nav") }?.forEach(::removeExtra) }
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        setContent { NotesTheme { AppScreens(container, asked, askedCaptions) } }
    }

    override fun onStart() {
        super.onStart()
        container.updates.checkNowAndThen()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        ask(intent)
    }

    private fun ask(intent: Intent) {
        // opened again from the list of recent apps, it is still the same intent
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (intent.action == SHARED) container.importer.offer(sharedSounds(this, intent))
        if (intent.hasExtra(CAPTIONS)) askedCaptions.value = true
        if (intent.hasExtra(UPDATE)) container.updates.open()
        if (intent.hasExtra(NOTE)) asked.value = intent.getLongExtra(NOTE, 0)
    }

    companion object {
        const val NOTE = "note"
        const val CAPTIONS = "captions"
        const val UPDATE = "update"

        /** Its clip data are sounds from another app. */
        const val SHARED = "app.tinyasr.notes.SHARED"
    }
}
