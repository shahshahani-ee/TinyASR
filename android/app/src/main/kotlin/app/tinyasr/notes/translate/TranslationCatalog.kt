package app.tinyasr.notes.translate

import app.tinyasr.notes.language.Catalog
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A language to translate from or into. [pack] names its files; two ways to write a language share them. */
@Serializable
data class TranslationLanguage(val code: String, val pack: String, val name: String, val native: String, val variant: String? = null) {
    val fullName get() = if (variant == null) name else "$name ($variant)"

    fun matches(query: String): Boolean =
        query.isBlank() || listOfNotNull(name, native, variant).any { it.contains(query.trim(), ignoreCase = true) }
}

/** From one language into another. */
data class Direction(val from: TranslationLanguage, val to: TranslationLanguage) {
    /** The files it needs: what all languages share, and for each of the two its words and one half of the work. */
    val parts get() = listOf(CORE, from.pack, "${from.pack}_in", to.pack, "${to.pack}_out")

    companion object {
        const val CORE = "core"

        /** All files of a language. */
        fun partsOf(pack: String) = listOf(pack, "${pack}_in", "${pack}_out")
    }
}

/** The files tinytranslate publishes (assets/translation.json, made by tools/make_translation_catalog.py). */
@Serializable
data class TranslationCatalog(val commit: String, val parts: List<Catalog.Model>, val languages: List<TranslationLanguage>) {
    fun language(code: String?): TranslationLanguage? = languages.find { it.code == code }

    /** What a note or captions in the [spoken] language of tinyasr are translated from; null if that can't be done. */
    fun spoken(spoken: String): TranslationLanguage? {
        if (spoken in UNKNOWN) return null
        return languages.find { it.pack == spoken.substringBefore('-').substringBefore('_') }
    }

    companion object {
        /** tinytranslate only knows the Kurdish of the north, and would make something up. */
        private val UNKNOWN = setOf("ku-Sorani")
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): TranslationCatalog = json.decodeFromString(text)
    }
}
