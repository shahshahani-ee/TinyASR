package app.tinyasr.notes.keyboard

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.tinyasr.notes.R
import app.tinyasr.notes.container
import app.tinyasr.notes.ui.NotesTheme

/** What the keyboard has to know of the field it types into. */
data class Target(
    /** What the enter key does there, if it isn't a new line. */
    val action: String? = null,
    /** Passwords are not spoken. */
    val secret: Boolean = false,
    /** A search or an address, not sentences. */
    val plain: Boolean = false,
    /** An action of the app's own, in place of those Android knows. */
    val customAction: Int? = null,
)

/**
 * Types what is said into any app, and only listens while it is visible: at once when somebody has just switched to
 * it, and then their other keyboard comes back; otherwise after a tap on its microphone.
 */
class VoiceKeyboard :
    InputMethodService(),
    LifecycleOwner,
    SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry get() = savedState.savedStateRegistry

    private var target by mutableStateOf(Target())
    private var allowed by mutableStateOf(false)

    private lateinit var visit: Visit

    /** What tells one field from another. */
    private var identity: List<Any?> = emptyList()

    /** Android may leave the keyboard as it is while the screen is off. */
    private val screenOff =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = container.dictation.cancel()
        }

    private val field =
        object : Field {
            override fun before(length: Int) = currentInputConnection?.getTextBeforeCursor(length, 0)

            override fun compose(text: String) {
                currentInputConnection?.setComposingText(text, 1)
            }

            override fun commit(text: String) {
                currentInputConnection?.commitText(text, 1)
            }

            override fun keep() {
                currentInputConnection?.finishComposingText()
            }
        }

    override fun onCreate() {
        super.onCreate()
        savedState.performRestore(null)
        visit = Visit(SystemClock.elapsedRealtime())
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        ContextCompat.registerReceiver(this, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onCreateInputView(): View {
        // Compose looks for these at the root of the window
        val window = window.window!!
        window.decorView.let {
            it.setViewTreeLifecycleOwner(this)
            it.setViewTreeSavedStateRegistryOwner(this)
        }
        return ComposeView(this).apply {
            setContent { NotesTheme { KeyboardPanel(container, target, allowed, keys) } }
        }
    }

    /** In the colors of the app, which may have changed since the keyboard was made. */
    private fun colorBar() {
        val window = window.window!!
        // from Android 15 on the keyboard reaches behind the bar by itself
        @Suppress("DEPRECATION")
        window.navigationBarColor = getColor(container.appearance.palette.value.ground)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = resources.getBoolean(R.bool.day)
    }

    private val keys =
        object : Keys {
            override fun listen() = startListening()

            override fun stop() = container.dictation.stop()

            override fun space() = afterSettling { currentInputConnection?.commitText(" ", 1) }

            override fun delete() = afterSettling { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) }

            // what was said last belongs into the message that this may send
            override fun enter() = container.dictation.stop {
                val custom = target.customAction
                if (custom == null) sendKeyChar('\n') else currentInputConnection?.performEditorAction(custom)
            }

            override fun otherKeyboard() {
                container.dictation.cancel()
                if (!goBack()) getSystemService<InputMethodManager>()!!.showInputMethodPicker()
            }

            override fun setUp() = startActivity(KeyboardSetupActivity.intent(this@VoiceKeyboard))

            override fun moreTranslations() = startActivity(KeyboardSetupActivity.intent(this@VoiceKeyboard, translation = true))
        }

    private fun afterSettling(key: () -> Unit) {
        container.dictation.cancel()
        key()
    }

    private fun startListening() {
        val container = container
        val language = container.languages.run { catalog.languages.forKeyboard(container.keyboardLanguage.code.value, state.value) }
        if (language == null || !allowed || target.secret || container.recorder.state.value != null) return
        val typing = Typing(field, target.plain)
        val listener =
            when (val typed = container.typed(language, container.keyboardLanguage.target.code.value)) {
                Typed.AsSpoken -> typing
                // the panel says what is missing
                is Typed.Impossible -> return
                is Typed.Translated -> {
                    val translation = container.translation
                    if (!translation.state.value.ready(typed.direction)) return
                    Interpreter(field, typing) { translation.translate(typed.direction, it) }
                }
            }
        container.dictation.start(container.languages.path(language), language, listener) {
            if (visit.goesBack) goBack()
        }
    }

    /** Whether there was another keyboard to go back to. */
    private fun goBack() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && switchToPreviousInputMethod()

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        colorBar()
        target = target(info)
        allowed = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        // some apps go from field to field without ending the input, and also restart it in the same one
        val now = listOf(info.packageName, info.fieldId, info.fieldName, info.inputType, info.imeOptions, info.hintText?.toString(), info.label?.toString())
        if (now != identity || target.secret) container.dictation.cancel()
        identity = now
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        if (visit.shown(SystemClock.elapsedRealtime())) startListening()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        visit.hidden()
        container.dictation.cancel()
        super.onFinishInputView(finishingInput)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    override fun onWindowHidden() {
        container.dictation.cancel()
        super.onWindowHidden()
    }

    override fun onDestroy() {
        container.dictation.cancel()
        unregisterReceiver(screenOff)
        super.onDestroy() // still calls onFinishInputView
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
    }

    /** On its side, a phone would show nothing of the app but a copy of the field. */
    override fun onEvaluateFullscreenMode() = false

    private fun target(info: EditorInfo): Target {
        val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
        val acts = info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0 && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED
        val label = info.actionLabel ?: if (acts) getTextForImeAction(action) else null
        val text = info.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT
        val number = info.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_NUMBER
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        return Target(
            action = label?.toString(),
            secret = (text && variation in SECRET) || (number && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD),
            customAction = info.actionId.takeIf { info.actionLabel != null },
            plain = !text || variation in ADDRESSES || (acts && action == EditorInfo.IME_ACTION_SEARCH),
        )
    }

    private companion object {
        val SECRET = setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        val ADDRESSES =
            setOf(InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_FILTER)
    }
}
