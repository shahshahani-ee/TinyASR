package app.tinyasr.notes.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tinyasr.notes.Container
import app.tinyasr.notes.translate.Direction
import app.tinyasr.notes.translate.TranslationTarget

/** Chooses the [target] for what is in the [spoken] language, and downloads what that takes. */
@Composable
internal fun TranslationChoice(container: Container, target: TranslationTarget, spoken: String?, canStop: Boolean, onBack: () -> Unit) {
    val translation = container.translation
    val code by target.code.collectAsStateWithLifecycle()
    val from = spoken?.let(translation.catalog::spoken)
    TranslationLanguagesScreen(
        translation = translation,
        from = from,
        chosen = translation.catalog.language(code),
        onChoose = {
            target.choose(it)
            if (from != null) translation.download(Direction(from, it))
            onBack()
        },
        onBack = onBack,
        impossible = spoken != null && from == null,
        onNone = if (canStop) ({
            target.choose(null)
            onBack()
        }) else null,
    )
}
