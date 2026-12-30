package app.tinyasr.notes.keyboard

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tinyasr.notes.Container
import app.tinyasr.notes.R
import app.tinyasr.notes.language.Download
import app.tinyasr.notes.language.Language
import app.tinyasr.notes.translate.Direction
import app.tinyasr.notes.translate.Translation
import app.tinyasr.notes.translate.TranslationLanguage
import app.tinyasr.notes.ui.Chip
import app.tinyasr.notes.ui.Glow
import app.tinyasr.notes.ui.LocalGlass
import app.tinyasr.notes.ui.RoundButton
import app.tinyasr.notes.ui.Wave
import app.tinyasr.notes.ui.explanation
import app.tinyasr.notes.ui.glass
import app.tinyasr.notes.ui.glassEdge
import app.tinyasr.notes.ui.megabytes
import app.tinyasr.notes.ui.percent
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

    fun moreTranslations()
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
    val into by container.keyboardLanguage.target.code.collectAsStateWithLifecycle()
    var choosing by remember { mutableStateOf<Choosing?>(null) }
    val needsSetup = language == null || !allowed
    val typed = if (language == null) Typed.AsSpoken else remember(language, into) { container.typed(language, into) }
    val missing = missingDirection(container, typed)
    val ready = !needsSetup && !target.secret && recording == null && typed !is Typed.Impossible && missing == null

    val view = LocalView.current
    DisposableEffect(dictating != null) {
        view.keepScreenOn = dictating != null
        if (dictating != null) choosing = null
        onDispose { view.keepScreenOn = false }
    }
    Glow(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)), fadeBelow = true) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(top = 8.dp, bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().height(48.dp), Alignment.Center) {
                when {
                    needsSetup ->
                        TextButton(keys::setUp, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary)) { Text(stringResource(R.string.keyboard_set_up)) }
                    choosing == Choosing.SPOKEN && dictating == null ->
                        LanguageChoice(container.languages.catalog.languages.filter(languages::installed), language) {
                            container.keyboardLanguage.choose(it)
                            choosing = null
                        }
                    choosing == Choosing.TYPED && dictating == null ->
                        TranslationTargets(container, language, into, onMore = { choosing = null; keys.moreTranslations() }) {
                            container.keyboardLanguage.target.choose(it)
                            choosing = null
                        }
                    else ->
                        Pills(language, typed, enabled = dictating == null) { choosing = it }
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
                    typed is Typed.Impossible -> R.string.translate_impossible
                    problem == DictationProblem.FAILED -> R.string.keyboard_failed
                    problem == DictationProblem.NOT_TRANSLATED && typed is Typed.Translated -> R.string.keyboard_not_translated
                    else -> R.string.keyboard_hint
                }
            Box(Modifier.fillMaxWidth().height(56.dp), Alignment.Center) {
                if (missing != null && !target.secret && !needsSetup && recording == null && dictating == null) {
                    MissingTranslation(container.translation, missing)
                } else if (hint == null) {
                    Wave(dictating?.levels.orEmpty(), running = true)
                } else {
                    Text(stringResource(hint), Modifier.padding(horizontal = 24.dp), MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 3, style = MaterialTheme.typography.bodyMedium)
                }
            }
            KeyRow(dictating != null, dictating?.finishing != true && (ready || dictating != null), target.action, keys)
        }
    }
}

private enum class Choosing { SPOKEN, TYPED }

/** What is still to be downloaded before it can be typed as wanted. */
@Composable
private fun missingDirection(container: Container, typed: Typed): Direction? {
    if (typed !is Typed.Translated) return null
    val state by container.translation.state.collectAsStateWithLifecycle()
    return typed.direction.takeUnless(state::ready)
}

/** Which language is spoken, and which one is typed. */
@Composable
private fun Pills(language: Language, typed: Typed, enabled: Boolean, onChoose: (Choosing) -> Unit) =
    Row(Modifier.padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        val into =
            when (typed) {
                Typed.AsSpoken -> null
                is Typed.Translated -> typed.direction.to
                is Typed.Impossible -> typed.to
            }
        Pill({ onChoose(Choosing.SPOKEN) }, enabled, Modifier.weight(1f, fill = false)) {
            Text(language.fullName, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (enabled) Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.keyboard_change_language))
        }
        Pill({ onChoose(Choosing.TYPED) }, enabled, if (into == null) Modifier else Modifier.weight(1f, fill = false)) {
            Icon(painterResource(R.drawable.ic_translate), stringResource(R.string.keyboard_translate), Modifier.size(20.dp))
            if (into != null) Text(into.fullName, Modifier.padding(start = 8.dp).weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

@Composable
private fun Pill(onClick: () -> Unit, enabled: Boolean, modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    val text = MaterialTheme.colorScheme.onSurfaceVariant
    val pane = LocalGlass.current.pane
    TextButton(
        onClick,
        modifier,
        enabled,
        colors = ButtonDefaults.textButtonColors(containerColor = pane, contentColor = text, disabledContainerColor = pane, disabledContentColor = text),
        border = glassEdge(),
        content = content,
    )
}

/** The way to a translation that isn't on this phone yet, in the place of the hint. */
@Composable
private fun MissingTranslation(translation: Translation, direction: Direction) {
    val state by translation.state.collectAsStateWithLifecycle()
    val names = stringResource(R.string.translate_direction, direction.from.name, direction.to.name)
    when (val download = state.downloads[direction]) {
        is Download.Running ->
            Text(stringResource(R.string.downloading_language, names, percent(download.share)), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        else ->
            TextButton({ translation.download(direction) }) {
                val text =
                    if (download is Download.Failed) {
                        stringResource(download.problem.explanation)
                    } else {
                        stringResource(R.string.download_language, names, megabytes(translation.missingBytes(direction, state)))
                    }
                Text(text, textAlign = TextAlign.Center, maxLines = 2)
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
    Chips { items(all, key = { it.code }) { Chip(it.fullName, it == chosen) { onChoose(it) } } }

/** Those that are on this phone; [onMore] leads to all others. */
@Composable
private fun TranslationTargets(container: Container, spoken: Language, chosen: String?, onMore: () -> Unit, onChoose: (TranslationLanguage?) -> Unit) {
    val translation = container.translation
    val state by translation.state.collectAsStateWithLifecycle()
    val from = translation.catalog.spoken(spoken.code)
    val here = translation.catalog.languages.filter { it.code == chosen || (from != null && it.pack != from.pack && state.ready(Direction(from, it))) }
    Chips {
        item { Chip(stringResource(R.string.keyboard_as_spoken), chosen == null) { onChoose(null) } }
        items(here, key = { it.code }) { Chip(it.fullName, it.code == chosen) { onChoose(it) } }
        item { Chip(stringResource(R.string.other_language), false, onMore) }
    }
}

@Composable
private fun Chips(content: LazyListScope.() -> Unit) =
    LazyRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), content = content)

private val KEY = 52.dp
private const val HOLD_MS = 400L
private const val REPEAT_MS = 50L
