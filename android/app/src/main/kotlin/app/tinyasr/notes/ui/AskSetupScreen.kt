package app.tinyasr.notes.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.tinyasr.notes.Container
import app.tinyasr.notes.R
import app.tinyasr.notes.ask.AiAccess
import app.tinyasr.notes.ask.AiException
import app.tinyasr.notes.ask.AiProblem
import app.tinyasr.notes.ask.AiProvider
import app.tinyasr.notes.ask.AskSettings
import app.tinyasr.notes.ask.Asker
import app.tinyasr.notes.logged
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val OPENROUTER = "https://openrouter.ai/api/v1"
private const val OPENAI = "https://api.openai.com/v1"

/** What is entered here is only stored once it has worked. The key is kept out of saved states, which Android writes to disk. */
class AskSetupModel(private val asker: Asker, private val settings: AskSettings) : ViewModel() {
    constructor(container: Container) : this(container.asker, container.askSettings)

    val setup = settings.setup
    private val saved = setup.value

    var provider by mutableStateOf(saved?.provider ?: AiProvider.ANTHROPIC)
        private set
    var address by mutableStateOf(saved?.address?.ifEmpty { null } ?: OPENROUTER)
        private set
    var model by mutableStateOf(saved?.model ?: provider.model)
        private set
    var key by mutableStateOf("")
        private set

    var busy by mutableStateOf(false)
        private set
    var problem by mutableStateOf<AiException?>(null)
        private set

    /** To choose from, once they are loaded. */
    var models by mutableStateOf<List<String>?>(null)
        private set
    private var work: Job? = null

    /** The stored key goes only to whom it was entered for. */
    val keyKept get() = setup.value?.let { it.provider == provider && (provider != AiProvider.OPENAI_COMPATIBLE || it.address == address.trim()) } ?: false
    val hasKey get() = key.isNotBlank() || keyKept

    fun choose(provider: AiProvider) {
        if (provider == this.provider) return
        change()
        this.provider = provider
        model = setup.value?.takeIf { it.provider == provider }?.model ?: provider.model
        key = ""
    }

    fun changeAddress(text: String) {
        change()
        address = text
    }

    fun changeKey(text: String) {
        change()
        key = text
    }

    fun changeModel(text: String) {
        change()
        model = text
        models = null
    }

    /** What was being tried is not what is entered any more. */
    private fun change() {
        work?.cancel()
        busy = false
        problem = null
    }

    private suspend fun access(): AiAccess {
        val key = key.trim().ifEmpty { if (keyKept) settings.access().key else throw AiException(AiProblem.NO_KEY) }
        return AiAccess(provider, key, model.trim(), if (provider == AiProvider.OPENAI_COMPATIBLE) address.trim() else "")
    }

    fun loadModels() = work { models = asker.models(access()).ifEmpty { throw AiException(AiProblem.EMPTY_ANSWER) } }

    fun closeModels() {
        models = null
    }

    /** It is on as entered here: time to go on. */
    var done by mutableStateOf(false)
        private set

    fun turnOn() =
        work {
            val access = access()
            asker.check(access)
            settings.turnOn(access)
            key = ""
            done = true
        }

    fun turnOff() {
        change()
        settings.turnOff()
        key = ""
    }

    private fun work(work: suspend () -> Unit) {
        change()
        busy = true
        this.work =
            viewModelScope.launch {
                try {
                    work()
                } catch (e: AiException) {
                    problem = e.logged()
                }
                busy = false
            }
    }
}

@Composable
fun AskSetupScreen(model: AskSetupModel, onDone: () -> Unit, onOff: () -> Unit, onBack: () -> Unit) {
    val setup by model.setup.collectAsStateWithLifecycle()
    LaunchedEffect(model.done) { if (model.done) onDone() }
    Column(Modifier.fillMaxSize().imePadding()) {
        TopRow(onBack)
        Page(Modifier.weight(1f).navigationBarsPadding().padding(bottom = PaneMargin)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(Gutter)) {
                Text(stringResource(R.string.ask_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.displaySmall)
                Text(
                    stringResource(R.string.ask_setup_about),
                    Modifier.padding(top = 8.dp, bottom = 16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Providers(model.provider, model::choose)
                Column(Modifier.padding(top = 16.dp), Arrangement.spacedBy(12.dp)) {
                    if (model.provider == AiProvider.OPENAI_COMPATIBLE) AddressField(model)
                    KeyField(model, setup?.keyEnd)
                    ModelField(model)
                    WhatIsSent(model)
                    Finish(model, on = setup != null, onOff)
                }
            }
        }
    }
    model.models?.let { ModelsDialog(it, model::changeModel, model::closeModels) }
}

@Composable
private fun Providers(chosen: AiProvider, onChoose: (AiProvider) -> Unit) =
    Column(Modifier.selectableGroup()) {
        for (provider in AiProvider.entries) {
            Row(
                Modifier.fillMaxWidth().selectable(provider == chosen, role = Role.RadioButton) { onChoose(provider) }.heightIn(min = 56.dp).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(provider == chosen, onClick = null)
                Column(Modifier.padding(start = 16.dp)) {
                    Text(stringResource(provider.title), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(provider.hint), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }

@Composable
private fun AddressField(model: AskSetupModel) =
    Column {
        OutlinedTextField(
            model.address,
            model::changeAddress,
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.ask_address)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
        )
        Row {
            TextButton({ model.changeAddress(OPENROUTER) }) { Text("OpenRouter") }
            TextButton({ model.changeAddress(OPENAI) }) { Text("OpenAI") }
        }
    }

@Composable
private fun KeyField(model: AskSetupModel, keyEnd: String?) =
    OutlinedTextField(
        model.key,
        model::changeKey,
        Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.ask_key)) },
        supportingText = { Text(keyHint(model, keyEnd)) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
    )

@Composable
private fun keyHint(model: AskSetupModel, keyEnd: String?): String =
    when {
        !model.keyKept || model.key.isNotEmpty() -> stringResource(R.string.ask_key_about)
        keyEnd.isNullOrEmpty() -> stringResource(R.string.ask_key_kept_short)
        else -> stringResource(R.string.ask_key_kept, keyEnd)
    }

@Composable
private fun ModelField(model: AskSetupModel) =
    Column {
        OutlinedTextField(
            model.model,
            model::changeModel,
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.ask_model)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
        )
        TextButton(model::loadModels, enabled = model.hasKey && !model.busy) { Text(stringResource(R.string.ask_models)) }
    }

/** Right above the button that agrees to it, and by name. */
@Composable
private fun WhatIsSent(model: AskSetupModel) {
    val colors = MaterialTheme.colorScheme
    val recipient = recipient(model.provider, model.address)
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = colors.primaryContainer, contentColor = colors.onPrimaryContainer) {
        Column(Modifier.padding(Gutter), Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.ask_privacy_title, recipient), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.ask_privacy_text, recipient), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Finish(model: AskSetupModel, on: Boolean, onOff: () -> Unit) =
    Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        model.problem?.let { ProblemText(it.problem, it.said) }
        if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 12.dp))
        Button(
            model::turnOn,
            Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 56.dp),
            enabled = !model.busy && model.hasKey && model.model.isNotBlank(),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary),
        ) {
            Text(stringResource(if (model.busy) R.string.ask_checking else if (on) R.string.ask_save else R.string.ask_turn_on), style = MaterialTheme.typography.titleSmall)
        }
        if (on) {
            TextButton({
                model.turnOff()
                onOff()
            }) { Text(stringResource(R.string.ask_turn_off), color = MaterialTheme.colorScheme.error) }
        }
    }

@Composable
private fun ModelsDialog(models: List<String>, onChoose: (String) -> Unit, onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val found = remember(models, query) { models.filter { it.contains(query.trim(), ignoreCase = true) } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.ask_model)) },
        text = {
            Column {
                SearchField(query, { query = it }, stringResource(R.string.ask_search_models))
                LazyColumn(Modifier.padding(top = 8.dp)) {
                    items(found) { name ->
                        Text(name, Modifier.fillMaxWidth().clickable(role = Role.Button) { onChoose(name) }.padding(vertical = 14.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

private val AiProvider.title
    get() =
        when (this) {
            AiProvider.ANTHROPIC -> R.string.ask_anthropic
            AiProvider.OPENAI_COMPATIBLE -> R.string.ask_openai
            AiProvider.GEMINI -> R.string.ask_gemini
        }

private val AiProvider.hint
    get() =
        when (this) {
            AiProvider.ANTHROPIC -> R.string.ask_anthropic_hint
            AiProvider.OPENAI_COMPATIBLE -> R.string.ask_openai_hint
            AiProvider.GEMINI -> R.string.ask_gemini_hint
        }

/** Who gets what is sent: a company, or the server at [address]. */
@Composable
fun recipient(provider: AiProvider, address: String): String =
    when (provider) {
        AiProvider.ANTHROPIC -> stringResource(R.string.ask_anthropic)
        AiProvider.GEMINI -> stringResource(R.string.ask_google)
        AiProvider.OPENAI_COMPATIBLE -> host(address) ?: stringResource(R.string.ask_provider)
    }

/** Read just as when it is sent there. */
private fun host(address: String): String? = address.trim().toHttpUrlOrNull()?.host

/** What went wrong and what to do; where that can only be vague, also what the provider said. */
@Composable
fun ProblemText(problem: AiProblem, said: String?) =
    Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(4.dp)) {
        Text(stringResource(problem.explanation), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)
        if (said != null && problem in VAGUE) {
            Text(stringResource(R.string.ask_problem_said, said), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }

private val VAGUE = setOf(AiProblem.BAD_REQUEST, AiProblem.BAD_KEY, AiProblem.MODEL_DOWN, AiProblem.SERVER, AiProblem.UNKNOWN)

private val AiProblem.explanation
    get() =
        when (this) {
            AiProblem.NO_KEY -> R.string.ask_problem_no_key
            AiProblem.KEY_NOT_STORED -> R.string.ask_problem_key_not_stored
            AiProblem.NOTHING_WRITTEN -> R.string.ask_problem_nothing_written
            AiProblem.BAD_KEY -> R.string.ask_problem_bad_key
            AiProblem.NO_CREDIT -> R.string.ask_problem_no_credit
            AiProblem.RATE_LIMIT -> R.string.ask_problem_rate_limit
            AiProblem.DAILY_LIMIT -> R.string.ask_problem_daily_limit
            AiProblem.BUSY_SHARED -> R.string.ask_problem_busy_shared
            AiProblem.BAD_MODEL_NAME -> R.string.ask_problem_model_name
            AiProblem.MODEL_NOT_FOUND -> R.string.ask_problem_model
            AiProblem.MODEL_DOWN -> R.string.ask_problem_model_down
            AiProblem.NOT_CHAT_MODEL -> R.string.ask_problem_not_chat
            AiProblem.DATA_POLICY -> R.string.ask_problem_data_policy
            AiProblem.REGION -> R.string.ask_problem_region
            AiProblem.BAD_ADDRESS -> R.string.ask_problem_address
            AiProblem.BAD_REQUEST -> R.string.ask_problem_request
            AiProblem.TOO_LONG -> R.string.ask_problem_too_long
            AiProblem.OFFLINE -> R.string.ask_problem_offline
            AiProblem.SLOW -> R.string.ask_problem_slow
            AiProblem.SERVER -> R.string.ask_problem_server
            AiProblem.REFUSED -> R.string.ask_problem_refused
            AiProblem.EMPTY_ANSWER -> R.string.ask_problem_empty
            AiProblem.UNKNOWN -> R.string.ask_problem_unknown
        }
