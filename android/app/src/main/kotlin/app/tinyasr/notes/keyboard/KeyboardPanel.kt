package app.tinyasr.notes.keyboard

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tinyasr.notes.Container
import app.tinyasr.notes.R
import app.tinyasr.notes.language.Language
import app.tinyasr.notes.ui.Glow
import app.tinyasr.notes.ui.LocalGlass
import app.tinyasr.notes.ui.RoundButton
import app.tinyasr.notes.ui.Wave
import app.tinyasr.notes.ui.glass
import app.tinyasr.notes.ui.glassEdge
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the keys do. */
interface Keys {
    fun listen()

    fun stop()

    fun space()

    fun delete()

    fun enter()

    fun otherKeyboard()

    fun setUp()
}

/** The keyboard: a microphone, and the few keys that speech can't replace. The words appear in the app above it. */
@Composable
fun KeyboardPanel(container: Container, target: Target, allowed: Boolean, keys: Keys) {
    val dictating by container.dictation.state.collectAsStateWithLifecycle()
    val problem by container.dictation.problem.collectAsStateWithLifecycle()
    val recording by container.recorder.state.collectAsStateWithLifecycle()
    val languages by container.languages.state.collectAsStateWithLifecycle()
    val code by container.keyboardLanguage.code.collectAsStateWithLifecycle()
    val language = container.languages.catalog.languages.forKeyboard(code, languages)
    var choosing by remember { mutableStateOf(false) }
    val needsSetup = language == null || !allowed
    val ready = !needsSetup && !target.secret && recording == null

    val view = LocalView.current
    DisposableEffect(dictating != null) {
        view.keepScreenOn = dictating != null
        if (dictating != null) choosing = false
        onDispose { view.keepScreenOn = false }
    }
    Glow(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)), fadeBelow = true) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(top = 8.dp, bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().height(48.dp), Alignment.Center) {
                when {
                    needsSetup ->
                        TextButton(keys::setUp, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary)) { Text(stringResource(R.string.keyboard_set_up)) }
                    choosing && dictating == null ->
                        LanguageChoice(container.languages.catalog.languages.filter(languages::installed), language) {
                            container.keyboardLanguage.choose(it)
                            choosing = false
                        }
                    else ->
                        TextButton(
                            { choosing = true },
                            enabled = dictating == null,
                            colors =
                                MaterialTheme.colorScheme.onSurfaceVariant.let { text ->
                                    val pane = LocalGlass.current.pane
                                    ButtonDefaults.textButtonColors(containerColor = pane, contentColor = text, disabledContainerColor = pane, disabledContentColor = text)
                                },
                            border = glassEdge(),
                        ) {
                            Text(language.fullName)
                            if (dictating == null) Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.keyboard_change_language))
                        }
                }
            }
            val hint =
                when {
                    target.secret -> R.string.keyboard_secret
                    needsSetup -> R.string.keyboard_not_ready
                    recording != null -> R.string.keyboard_recording
                    dictating?.finishing == true -> R.string.keyboard_finishing
                    dictating?.silenced == true -> R.string.silenced
                    dictating?.hearing == true -> null
                    dictating != null -> R.string.opening_microphone
                    problem == DictationProblem.NO_MICROPHONE -> R.string.no_microphone
                    problem == DictationProblem.FAILED -> R.string.keyboard_failed
                    else -> R.string.keyboard_hint
                }
            Box(Modifier.fillMaxWidth().height(56.dp), Alignment.Center) {
                if (hint == null) {
                    Wave(dictating?.levels.orEmpty(), running = true)
                } else {
                    Text(stringResource(hint), Modifier.padding(horizontal = 24.dp), MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 3, style = MaterialTheme.typography.bodyMedium)
                }
            }
            KeyRow(dictating != null, dictating?.finishing != true && (ready || dictating != null), target.action, keys)
        }
    }
}

/** The same in every language, as on other keyboards. */
@Composable
private fun KeyRow(listening: Boolean, enabled: Boolean, action: String?, keys: Keys) =
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            RoundButton(painterResource(R.drawable.ic_keyboard), stringResource(R.string.keyboard_other), keys::otherKeyboard, size = KEY)
            RoundButton(painterResource(R.drawable.ic_space), stringResource(R.string.keyboard_space), keys::space, size = KEY)
            RoundButton(
                painterResource(if (listening) R.drawable.ic_stop else R.drawable.ic_mic),
                stringResource(if (listening) R.string.keyboard_stop else R.string.keyboard_speak),
                if (listening) keys::stop else keys::listen,
                size = 84.dp,
                main = enabled,
                enabled = enabled,
            )
            DeleteKey(keys::delete)
            RoundButton(painterResource(R.drawable.ic_enter), action ?: stringResource(R.string.keyboard_new_line), keys::enter, size = KEY)
        }
    }

/** Goes on deleting while it is held. */
@Composable
private fun DeleteKey(onDelete: () -> Unit) {
    val delete by rememberUpdatedState(onDelete)
    val description = stringResource(R.string.keyboard_delete)
    Box(
        Modifier
            .size(KEY)
            .glass(CircleShape)
            .semantics {
                role = Role.Button
                contentDescription = description
                onClick {
                    delete()
                    true
                }
            }.pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        coroutineScope {
                            delete()
                            val more =
                                launch {
                                    delay(HOLD_MS)
                                    while (true) {
                                        delete()
                                        delay(REPEAT_MS)
                                    }
                                }
                            tryAwaitRelease()
                            more.cancel()
                        }
                    },
                )
            },
        Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_delete_back), null, Modifier.size(KEY * 0.45f), MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun LanguageChoice(all: List<Language>, chosen: Language?, onChoose: (Language) -> Unit) =
    LazyRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        items(all, key = { it.code }) {
            FilterChip(
                selected = it == chosen,
                onClick = { onChoose(it) },
                label = { Text(it.fullName) },
                colors =
                    FilterChipDefaults.filterChipColors(
                        labelColor = MaterialTheme.colorScheme.onSurface,
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    ),
            )
        }
    }

private val KEY = 52.dp
private const val HOLD_MS = 400L
private const val REPEAT_MS = 50L
