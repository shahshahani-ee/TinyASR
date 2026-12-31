package app.tinyasr.notes.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.tinyasr.notes.Container
import app.tinyasr.notes.R
import app.tinyasr.notes.TAG
import app.tinyasr.notes.keyboard.KeyboardSetupActivity
import app.tinyasr.notes.record.Early
import app.tinyasr.notes.record.Ending
import app.tinyasr.notes.record.ImportProblem
import app.tinyasr.notes.record.RecordingService
import app.tinyasr.notes.update.UpdateNews
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private const val NOTES = "notes"
private const val RECORDING = "recording"
private const val NOTE = "note"
private const val LANGUAGES = "languages"
private const val SETTINGS = "settings"
private const val WRITE_AGAIN = "write-again"
private const val ASK = "ask"
private const val ASK_SETUP = "ask-setup"
private const val SHARED_LANGUAGE = "shared-language"
private const val CAPTIONS = "captions"
private const val CAPTIONS_LANGUAGE = "captions-language"
private const val TRANSLATION = "translation"
private const val TRANSLATION_LANGUAGE = "translation-language"
private const val CAPTIONS_TRANSLATION = "captions-translation"
private const val ID = "id"
private const val AT = "at"
private const val QUESTION = "question"

/** All screens, and what leads from one to another. */
@Composable
fun AppScreens(container: Container, asked: MutableStateFlow<Long?>, askedCaptions: MutableStateFlow<Boolean>) {
    val navigation = rememberNavController()
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbars = remember { SnackbarHostState() }
    val recording by container.recorder.state.collectAsStateWithLifecycle()
    val ending by container.recorder.ending.collectAsStateWithLifecycle()

    val onDenied: () -> Unit = {
        scope.launch {
            val answer = snackbars.showSnackbar(resources.getString(R.string.microphone_needed), resources.getString(R.string.open_settings))
            if (answer == SnackbarResult.ActionPerformed) context.openAppSettings()
        }
    }
    val record = rememberMicrophone(
        notifications = true,
        onAllowed = {
            RecordingService.start(context)
            navigation.open(RECORDING)
        },
        onDenied = onDenied,
    )
    val caption = rememberMicrophone(notifications = false, onAllowed = { navigation.open(CAPTIONS) }, onDenied = onDenied)

    LaunchedEffect(ending) {
        val how = ending ?: return@LaunchedEffect
        container.recorder.endingSeen()
        val recordingShown = navigation.currentDestination?.route == RECORDING
        if (recordingShown) navigation.popBackStack(NOTES, inclusive = false)
        if (how is Ending.Saved && recordingShown) navigation.open("$NOTE/${how.noteId}")
        val message =
            when (how) {
                is Ending.Saved ->
                    when (how.early) {
                        null -> null
                        Early.FAILED -> R.string.cut_short
                        Early.NO_SPACE -> R.string.cut_short_space
                        Early.LONGEST -> R.string.cut_short_longest
                    }
                Ending.NoMicrophone -> R.string.no_microphone
                Ending.NotStored -> R.string.not_stored
            }
        // in the outer scope: this effect ends as soon as the ending is marked as seen
        if (message != null) scope.launch { snackbars.showSnackbar(resources.getString(message), duration = SnackbarDuration.Long) }
    }

    val askedNote by asked.collectAsStateWithLifecycle()
    LaunchedEffect(askedNote) {
        val id = askedNote ?: return@LaunchedEffect
        if (container.notes.get(id)?.deleted == false) {
            navigation.popBackStack(NOTES, inclusive = false)
            navigation.open("$NOTE/$id")
        }
        asked.value = null
    }

    val captionsAsked by askedCaptions.collectAsStateWithLifecycle()
    LaunchedEffect(captionsAsked) {
        if (!captionsAsked) return@LaunchedEffect
        if (!navigation.popBackStack(CAPTIONS, inclusive = false)) navigation.open(CAPTIONS)
        askedCaptions.value = false
    }

    val imported by container.importer.ending.collectAsStateWithLifecycle()
    LaunchedEffect(imported) {
        val how = imported ?: return@LaunchedEffect
        container.importer.endingSeen()
        // a recording that is being made stays in front
        if (how.notes.isNotEmpty() && navigation.currentDestination?.route != RECORDING) {
            navigation.popBackStack(NOTES, inclusive = false)
            how.notes.singleOrNull()?.let { navigation.open("$NOTE/$it") }
        }
        val message =
            when (how.problem) {
                null -> return@LaunchedEffect
                ImportProblem.UNREADABLE -> R.string.shared_unreadable
                ImportProblem.NO_SPACE -> R.string.shared_no_space
                ImportProblem.LONGEST -> R.string.shared_longest
            }
        scope.launch { snackbars.showSnackbar(resources.getString(message), duration = SnackbarDuration.Long) }
    }

    fun delete(id: Long) {
        scope.launch {
            container.storing { container.notes.delete(id) }
            val answer = snackbars.showSnackbar(resources.getString(R.string.note_deleted), resources.getString(R.string.undo), duration = SnackbarDuration.Long)
            // if the app ends before this, the note is purged at its next start
            container.storing { if (answer == SnackbarResult.ActionPerformed) container.notes.restore(id) else container.notes.purge(id) }
        }
    }

    Glow(Modifier.fillMaxSize()) {
        NavHost(navigation, startDestination = NOTES) {
            composable(NOTES) {
                NotesScreen(
                    model = viewModel { NotesModel(container) },
                    onOpen = { navigation.open("$NOTE/$it") },
                    onRecord = record,
                    onRecording = { navigation.open(RECORDING) },
                    onLanguages = { navigation.open(LANGUAGES) },
                    onAsk = { navigation.open(if (container.askSettings.setup.value == null) ASK_SETUP else "$ASK?$QUESTION=${Uri.encode(it)}") },
                    onCaptions = caption,
                    onUpdate = { container.updates.open() },
                    onSettings = { navigation.open(SETTINGS) },
                )
            }
            composable(CAPTIONS) {
                CaptionsScreen(
                    model = viewModel { CaptionsModel(container, createSavedStateHandle()) },
                    onLanguages = { navigation.open(CAPTIONS_LANGUAGE) },
                    onTranslate = { navigation.open(CAPTIONS_TRANSLATION) },
                    onDenied = onDenied,
                    onBack = { navigation.popBackStack() },
                )
            }
            composable(CAPTIONS_LANGUAGE) {
                LanguagesScreen(
                    languages = container.languages,
                    chosen = captionsLanguage(container),
                    title = R.string.captions_languages,
                    onChoose = {
                        container.captionSettings.choose(it)
                        container.languages.download(it)
                        navigation.popBackStack()
                    },
                    onBack = { navigation.popBackStack() },
                )
            }
            composable(CAPTIONS_TRANSLATION) {
                val target = container.captionSettings.target
                TranslationChoice(container, target, captionsLanguage(container)?.code, canStop = true) { navigation.popBackStack() }
            }
            composable("$TRANSLATION/{$ID}", listOf(navArgument(ID) { type = NavType.LongType })) { entry ->
                val id = entry.arguments!!.getLong(ID)
                TranslationScreen(
                    model = viewModel { TranslationModel(id, container) },
                    onLanguages = { navigation.open("$TRANSLATION_LANGUAGE/$id") },
                    onBack = { navigation.popBackStack() },
                )
            }
            composable("$TRANSLATION_LANGUAGE/{$ID}", listOf(navArgument(ID) { type = NavType.LongType })) { entry ->
                val note by remember { container.notes.watch(entry.arguments!!.getLong(ID)) }.collectAsStateWithLifecycle(null)
                TranslationChoice(container, container.translationTarget, note?.language, canStop = false) { navigation.popBackStack() }
            }
            composable(RECORDING) {
                RecordingScreen(
                    recording = recording,
                    recorder = container.recorder,
                    onLeave = { navigation.popBackStack(NOTES, inclusive = false) },
                )
            }
            composable("$NOTE/{$ID}?$AT={$AT}", listOf(navArgument(ID) { type = NavType.LongType }, navArgument(AT) { type = NavType.LongType; defaultValue = -1L })) { entry ->
                val id = entry.arguments!!.getLong(ID)
                val at = entry.arguments!!.getLong(AT).takeIf { it >= 0 }
                NoteScreen(
                    model = viewModel { NoteModel(id, container, at) },
                    onBack = { navigation.popBackStack() },
                    onTranslate = {
                        navigation.open("$TRANSLATION/$id")
                        if (container.translationTarget.code.value == null) navigation.open("$TRANSLATION_LANGUAGE/$id")
                    },
                    onWriteAgain = { navigation.open("$WRITE_AGAIN/$id") },
                    onDelete = {
                        navigation.popBackStack(NOTES, inclusive = false)
                        delete(id)
                    },
                    onRemoved = { undo ->
                        scope.launch {
                            val answer = snackbars.showSnackbar(resources.getString(R.string.removed), resources.getString(R.string.undo), duration = SnackbarDuration.Short)
                            if (answer == SnackbarResult.ActionPerformed) undo()
                        }
                    },
                )
            }
            composable("$ASK?$QUESTION={$QUESTION}", listOf(navArgument(QUESTION) { defaultValue = "" })) { entry ->
                AskScreen(
                    model = viewModel { AskModel(container, entry.arguments?.getString(QUESTION).orEmpty()) },
                    onOpen = { navigation.open("$NOTE/${it.noteId}?$AT=${it.atMs}") },
                    onSetup = { navigation.open(ASK_SETUP) },
                    onBack = { navigation.popBackStack() },
                )
            }
            composable(ASK_SETUP) {
                AskSetupScreen(
                    model = viewModel { AskSetupModel(container) },
                    onDone = {
                        navigation.popBackStack()
                        // from the list, this leads on; from a question, back to it
                        if (navigation.currentDestination?.route == NOTES) navigation.open(ASK)
                    },
                    onOff = { navigation.popBackStack(NOTES, inclusive = false) },
                    onBack = { navigation.popBackStack() },
                )
            }
            composable(LANGUAGES) {
                LanguagesScreen(
                    languages = container.languages,
                    chosen = container.languages.state.collectAsStateWithLifecycle().value.selected,
                    onChoose = {
                        container.languages.select(it)
                        container.languages.download(it)
                        navigation.popBackStack()
                    },
                    onBack = { navigation.popBackStack() },
                )
            }
            composable(SETTINGS) {
                SettingsScreen(
                    appearance = container.appearance,
                    updates = container.updates,
                    onKeyboard = { context.startActivity(Intent(context, KeyboardSetupActivity::class.java)) },
                    onBack = { navigation.popBackStack() },
                )
            }
            composable(SHARED_LANGUAGE) {
                LanguagesScreen(
                    languages = container.languages,
                    chosen = null,
                    title = R.string.shared_languages,
                    onChoose = {
                        navigation.popBackStack()
                        container.importer.start(it)
                    },
                    onBack = { navigation.popBackStack() },
                )
            }
            composable("$WRITE_AGAIN/{$ID}", listOf(navArgument(ID) { type = NavType.LongType })) { entry ->
                LanguagesScreen(
                    languages = container.languages,
                    chosen = null,
                    again = true,
                    onChoose = {
                        container.transcriber.transcribe(entry.arguments!!.getLong(ID), it)
                        navigation.popBackStack()
                    },
                    onBack = { navigation.popBackStack() },
                )
            }
        }
        val importing by container.importer.state.collectAsStateWithLifecycle()
        val route = navigation.currentBackStackEntryAsState().value?.destination?.route
        importing?.takeIf { route != SHARED_LANGUAGE }?.let {
            SharedSounds(it, container.importer.choices, container.importer::start, onMore = { navigation.open(SHARED_LANGUAGE) }, onCancel = container.importer::cancel)
        }
        Updating(container, busy = recording != null || importing != null)
        SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(bottom = 112.dp))
    }
}

/** The new version, when somebody asks for it. Installing it ends the app, so not while it is [busy]. */
@Composable
private fun Updating(container: Container, busy: Boolean) {
    val context = LocalContext.current
    val updates = container.updates
    val update by updates.state.collectAsStateWithLifecycle()
    val opened by updates.opened.collectAsStateWithLifecycle()
    val installing by updates.installing.collectAsStateWithLifecycle()
    LaunchedEffect(installing) {
        val file = installing ?: return@LaunchedEffect
        updates.installing.value = null
        if (updates.opened.value && !busy) context.open(container.updateNews.installer(file))
    }
    update?.takeIf { opened }?.let { new ->
        UpdateDialog(
            update = new,
            installed = updates.installed,
            replaceable = container.updateNews.replaceable,
            busy = busy,
            onUpdate = updates::download,
            onCancel = updates::cancel,
            onNews = { context.open(Intent(Intent.ACTION_VIEW, Uri.parse(UpdateNews.page(new.release)))) },
            onClose = { updates.opened.value = false },
        )
    }
}

private fun Context.open(intent: Intent) =
    try {
        startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "nothing opens it", e)
        Toast.makeText(this, R.string.update_no_app, Toast.LENGTH_LONG).show()
    }

/** Ignores the second of two quick taps. */
private fun NavHostController.open(route: String) = navigate(route) { launchSingleTop = true }

/** Asks for the microphone, then starts what needs it. Recording also asks for [notifications]; without them it only lacks its controls there. */
@Composable
internal fun rememberMicrophone(notifications: Boolean, onAllowed: () -> Unit, onDenied: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val ask =
        rememberLauncherForActivityResult(RequestMultiplePermissions()) { answers ->
            if (answers[Manifest.permission.RECORD_AUDIO] == true) onAllowed() else onDenied()
        }
    return {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            onAllowed()
        } else {
            val more = if (notifications && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
            ask.launch((listOf(Manifest.permission.RECORD_AUDIO) + more).toTypedArray())
        }
    }
}

private fun Context.openAppSettings() =
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
