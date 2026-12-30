package app.tinyasr.notes.keyboard

import app.tinyasr.notes.Container
import app.tinyasr.notes.language.Language
import app.tinyasr.notes.translate.Direction
import app.tinyasr.notes.translate.TranslationCatalog
import app.tinyasr.notes.translate.TranslationLanguage

/** In which language the keyboard types. */
sealed interface Typed {
    data object AsSpoken : Typed

    data class Translated(val direction: Direction) : Typed

    /** Nobody can translate what is spoken. */
    data class Impossible(val to: TranslationLanguage) : Typed
}

/** How something [spoken] is typed when it should be in the language [to]. */
fun TranslationCatalog.typed(spoken: String, to: String?): Typed {
    val target = language(to) ?: return Typed.AsSpoken
    val from = spoken(spoken) ?: return Typed.Impossible(target)
    return if (from.pack == target.pack) Typed.AsSpoken else Typed.Translated(Direction(from, target))
}

/** Leaves the translator alone if nobody asked for it. */
fun Container.typed(spoken: Language, to: String?): Typed = if (to == null) Typed.AsSpoken else translation.catalog.typed(spoken.code, to)
