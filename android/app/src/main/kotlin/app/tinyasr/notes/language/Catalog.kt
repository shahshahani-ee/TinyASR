package app.tinyasr.notes.language

import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The models tinyasr publishes (speech/assets/catalog.json, shared with the desktop apps). */
@Serializable
data class Catalog(val commit: String, val models: List<Model>) {
    /** [bytes]: size of the download (gzip); [blob]: its git blob hash. */
    @Serializable
    data class Model(val id: String, val bytes: Long, val blob: String, val langs: List<Lang> = emptyList())

    @Serializable
    data class Lang(val code: String, val name: String, val native: String, val variant: String? = null)

    /** Every language once, by name, with the model most dedicated to it. */
    val languages: List<Language> by lazy {
        models
            .sortedBy { it.langs.size }
            .flatMap { model -> model.langs.map { Language(it, model) } }
            .distinctBy { it.code }
            .sortedWith(compareBy({ it.name }, { it.lang.variant != null }))
    }

    fun language(code: String?): Language? = languages.find { it.code == code }

    /** The language of a phone set to [locale]. */
    fun matching(locale: Locale): Language? {
        val spoken = locale.language
        return languages.find { it.code.equals(locale.toLanguageTag(), ignoreCase = true) }
            ?: languages.find { it.code == spoken }
            ?: languages.find { it.code.substringBefore('-').substringBefore('_') == spoken }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): Catalog = json.decodeFromString(text)
    }
}

data class Language(val lang: Catalog.Lang, val model: Catalog.Model) {
    val code get() = lang.code
    val name get() = lang.name
    val fullName get() = if (lang.variant == null) lang.name else "${lang.name} (${lang.variant})"

    fun matches(query: String): Boolean =
        query.isBlank() || listOfNotNull(name, lang.native, lang.variant).any { it.contains(query.trim(), ignoreCase = true) }
}
