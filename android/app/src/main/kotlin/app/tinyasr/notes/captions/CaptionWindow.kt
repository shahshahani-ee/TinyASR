package app.tinyasr.notes.captions

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.provider.Settings
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.getSystemService
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.tinyasr.notes.R
import app.tinyasr.notes.TAG
import app.tinyasr.notes.ui.NotesTheme
import app.tinyasr.notes.ui.SmallCaptions
import kotlin.math.roundToInt

/** The small window over other apps. It can be moved and made larger, and stays inside of the screen. */
class CaptionWindow private constructor(private val service: LifecycleService, private val live: LiveCaptions, onOpen: () -> Unit) : SavedStateRegistryOwner {
    // its own: that of the service has already begun, and saved state can only be attached before that
    override val lifecycle = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this).apply { performRestore(null) }
    override val savedStateRegistry get() = savedState.savedStateRegistry

    private val manager = service.getSystemService<WindowManager>()!!
    private val density get() = service.resources.displayMetrics.density
    private val screenWidth get() = service.resources.displayMetrics.widthPixels
    private val screenHeight get() = service.resources.displayMetrics.heightPixels

    @SuppressLint("RtlHardcoded") // a finger moves it by places from the left
    private val place =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // typing and the back gesture stay with the app below
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            val size = live.settings.window
            gravity = Gravity.TOP or Gravity.LEFT
            width = (size.width * density).roundToInt()
            height = (size.height * density).roundToInt()
            x = (screenWidth - width) / 2
            y = (screenHeight * FIRST_PLACE).roundToInt()
            title = service.getString(R.string.captions)
        }

    private val view =
        ComposeView(ContextThemeWrapper(service, R.style.Theme_TinyNotes)).apply {
            setViewTreeLifecycleOwner(this@CaptionWindow)
            setViewTreeSavedStateRegistryOwner(this@CaptionWindow)
            setContent { NotesTheme { SmallCaptions(live, ::move, ::resize, onOpen, live::close) } }
        }

    private fun move(x: Float, y: Float) {
        place.x += x.roundToInt()
        place.y += y.roundToInt()
        fit()
    }

    private fun resize(x: Float, y: Float) {
        place.width += x.roundToInt()
        place.height += y.roundToInt()
        fit()
        live.settings.window = WindowSize((place.width / density).roundToInt(), (place.height / density).roundToInt())
    }

    /** Also after the phone was turned. */
    fun fit() {
        place.width = place.width.coerceIn((SMALLEST_WIDTH * density).roundToInt().coerceAtMost(screenWidth), screenWidth)
        place.height = place.height.coerceIn((SMALLEST_HEIGHT * density).roundToInt().coerceAtMost(screenHeight), screenHeight)
        place.x = place.x.coerceIn(0, screenWidth - place.width)
        place.y = place.y.coerceIn(0, screenHeight - place.height)
        if (view.isAttachedToWindow) manager.updateViewLayout(view, place)
    }

    private fun show() {
        fit()
        manager.addView(view, place)
        lifecycle.currentState = Lifecycle.State.RESUMED
    }

    fun close() {
        manager.removeViewImmediate(view)
        lifecycle.currentState = Lifecycle.State.DESTROYED
    }

    companion object {
        private const val SMALLEST_WIDTH = 220
        private const val SMALLEST_HEIGHT = 130

        /** How far down it appears at first. */
        private const val FIRST_PLACE = 0.55f

        /** Null if somebody has taken back the permission. */
        fun open(service: LifecycleService, live: LiveCaptions, onOpen: () -> Unit): CaptionWindow? =
            try {
                CaptionWindow(service, live, onOpen).apply { show() }
            } catch (e: WindowManager.BadTokenException) {
                Log.w(TAG, "no window over other apps", e)
                null
            }

        fun allowed(context: Context) = Settings.canDrawOverlays(context)
    }
}
