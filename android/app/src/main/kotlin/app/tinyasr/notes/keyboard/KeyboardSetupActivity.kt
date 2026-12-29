package app.tinyasr.notes.keyboard

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tinyasr.notes.Container
import app.tinyasr.notes.R
import app.tinyasr.notes.TAG
import app.tinyasr.notes.container
import app.tinyasr.notes.language.Download
import app.tinyasr.notes.ui.Glow
import app.tinyasr.notes.ui.Gutter
import app.tinyasr.notes.ui.LanguagesScreen
import app.tinyasr.notes.ui.NotesTheme
import app.tinyasr.notes.ui.Page
import app.tinyasr.notes.ui.PaneMargin
import app.tinyasr.notes.ui.Transcript
import app.tinyasr.notes.ui.TranslationChoice
import app.tinyasr.notes.ui.explanation
import app.tinyasr.notes.ui.megabytes
import app.tinyasr.notes.ui.percent

/** Leads through what Android wants before a keyboard can be used, and is a place to try it. */
class KeyboardSetupActivity : ComponentActivity() {
    private var place by mutableStateOf(Place.STEPS)

    /** Another app was in front of it. */
    private var left = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        place = savedInstanceState?.getString(PLACE)?.let(Place::valueOf) ?: if (intent.wantsTranslation) Place.ONLY_TRANSLATION else Place.STEPS
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        setContent { NotesTheme { Glow(Modifier.fillMaxSize()) { Setup(container, place, onPlace = { if (place == Place.ONLY_TRANSLATION) finish() else place = it }) } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        place =
            when {
                !intent.wantsTranslation -> Place.STEPS
                // from the field for trying it, or from another app that should come back afterwards
                !left && place != Place.ONLY_TRANSLATION -> Place.TRANSLATION
                else -> Place.ONLY_TRANSLATION
            }
    }

    override fun onResume() {
        super.onResume()
        left = false
    }

    override fun onStop() {
        left = true
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(PLACE, place.name)
    }

    companion object {
        private const val PLACE = "place"
        private const val TRANSLATION = "translation"
        private val Intent.wantsTranslation get() = getBooleanExtra(TRANSLATION, false)

        /** [translation]: only to choose into what is translated. */
        fun intent(context: Context, translation: Boolean = false): Intent =
            Intent(context, KeyboardSetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(TRANSLATION, translation)
    }
}

/** ONLY_TRANSLATION: it was asked for in another app, and leads back there. */
private enum class Place { STEPS, LANGUAGES, TRANSLATION, ONLY_TRANSLATION }

@Composable
private fun Setup(container: Container, place: Place, onPlace: (Place) -> Unit) {
    val languages by container.languages.state.collectAsStateWithLifecycle()
    val code by container.keyboardLanguage.code.collectAsStateWithLifecycle()
    val spoken = container.languages.catalog.languages.forKeyboard(code, languages)
    val back = { onPlace(Place.STEPS) }
    if (place != Place.STEPS) BackHandler(onBack = back)
    when (place) {
        Place.STEPS -> Steps(container, onLanguages = { onPlace(Place.LANGUAGES) }, onTranslation = { onPlace(Place.TRANSLATION) })
        Place.LANGUAGES ->
            LanguagesScreen(
                languages = container.languages,
                chosen = spoken,
                onChoose = {
                    container.keyboardLanguage.choose(it)
                    container.languages.download(it)
                    back()
                },
                onBack = back,
            )
        Place.TRANSLATION, Place.ONLY_TRANSLATION -> TranslationChoice(container, container.keyboardLanguage.target, spoken?.code, canStop = true, onBack = back)
    }
}

@Composable
private fun Steps(container: Container, onLanguages: () -> Unit, onTranslation: () -> Unit) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(context.mayRecord()) }
    var enabled by remember { mutableStateOf(context.keyboardEnabled()) }
    // both can be changed in the phone's settings
    LifecycleResumeEffect(Unit) {
        allowed = context.mayRecord()
        enabled = context.keyboardEnabled()
        onPauseOrDispose {}
    }
    Page(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(vertical = PaneMargin)) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Gutter)) {
            Text(stringResource(R.string.keyboard_name), Modifier.semantics { heading() }, style = MaterialTheme.typography.displaySmall)
            Text(
                stringResource(R.string.keyboard_about),
                Modifier.padding(top = 8.dp, bottom = 16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge,
            )
            val language = languageStep(container, onLanguages)
            if (language) TextButton(onTranslation, Modifier.padding(start = 32.dp)) { Text(stringResource(R.string.keyboard_translate)) }
            MicrophoneStep(allowed, current = language) { allowed = it }
            Step(3, stringResource(R.string.keyboard_step_enable), stringResource(R.string.keyboard_step_enable_text), enabled) {
                StepButton(stringResource(R.string.keyboard_enable), main = language && allowed) { context.open(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
            }
            if (language && allowed && enabled) TryIt()
        }
    }
}

/** Whether there is a language to listen in. */
@Composable
private fun languageStep(container: Container, onLanguages: () -> Unit): Boolean {
    val languages by container.languages.state.collectAsStateWithLifecycle()
    val code by container.keyboardLanguage.code.collectAsStateWithLifecycle()
    val catalog = container.languages.catalog
    val ready = catalog.languages.forKeyboard(code, languages)
    val wanted = catalog.language(code) ?: ready ?: languages.selected
    val download = wanted?.let(languages::download)
    val text =
        when {
            download is Download.Running -> stringResource(R.string.downloading_language, wanted.name, percent(download.share))
            download is Download.Failed -> stringResource(download.problem.explanation)
            ready != null -> ready.fullName
            else -> stringResource(R.string.keyboard_step_language_text)
        }
    Step(1, stringResource(R.string.languages), text, done = ready != null) {
        if (ready == null && wanted != null && download !is Download.Running) {
            StepButton(stringResource(R.string.download_language, wanted.name, wanted.model.megabytes), main = true) { container.languages.download(wanted) }
        }
    }
    TextButton(onLanguages, Modifier.padding(start = 32.dp)) { Text(stringResource(R.string.other_language)) }
    return ready != null
}

@Composable
private fun MicrophoneStep(allowed: Boolean, current: Boolean, onAnswer: (Boolean) -> Unit) {
    val context = LocalContext.current
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask =
        rememberLauncherForActivityResult(RequestPermission()) {
            refused = !it
            onAnswer(it)
        }
    Step(2, stringResource(R.string.keyboard_step_microphone), stringResource(R.string.keyboard_step_microphone_text), allowed) {
        StepButton(stringResource(R.string.keyboard_allow), main = current) { ask.launch(Manifest.permission.RECORD_AUDIO) }
        // after two refusals Android doesn't ask any more
        if (refused) {
            TextButton({ context.open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) }) {
                Text(stringResource(R.string.open_settings))
            }
        }
    }
}

@Composable
private fun TryIt() {
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    Step(4, stringResource(R.string.keyboard_step_try), stringResource(R.string.keyboard_step_try_text), done = false) {
        StepButton(stringResource(R.string.keyboard_choose), main = true) { context.getSystemService<InputMethodManager>()!!.showInputMethodPicker() }
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(top = 12.dp), label = { Text(stringResource(R.string.keyboard_try_field)) }, textStyle = Transcript, minLines = 3)
    }
}

@Composable
private fun Step(number: Int, title: String, text: String, done: Boolean, action: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Box(Modifier.padding(end = 16.dp).size(32.dp).background(if (done) colors.primary else colors.primaryContainer, CircleShape), Alignment.Center) {
            if (done) {
                Icon(Icons.Default.Check, stringResource(R.string.done), Modifier.size(20.dp), colors.onPrimary)
            } else {
                Text("$number", color = colors.onPrimaryContainer, style = MaterialTheme.typography.titleSmall)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, Modifier.padding(top = 2.dp), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            if (!done) action()
        }
    }
}

/** Filled when it is what to do next. */
@Composable
private fun StepButton(text: String, main: Boolean, onClick: () -> Unit) =
    Button(
        onClick,
        Modifier.padding(top = 8.dp),
        colors = if (main) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) else ButtonDefaults.filledTonalButtonColors(),
    ) { Text(text) }

private fun Context.mayRecord() = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

private fun Context.keyboardEnabled() = getSystemService<InputMethodManager>()!!.enabledInputMethodList.any { it.packageName == packageName }

private fun Context.open(intent: Intent) =
    try {
        startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "no such settings", e)
    }
