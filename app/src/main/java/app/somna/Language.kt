package app.somna

import java.text.Normalizer
import java.util.Locale

enum class Language(val tag: String, val nativeName: String) {
    SYSTEM("", ""),
    GERMAN("de", "Deutsch"),
    ENGLISH("en", "English"),
    SPANISH("es", "Español"),
    FRENCH("fr", "Français"),
    PORTUGUESE("pt", "Português"),
    RUSSIAN("ru", "Русский"),
    VIETNAMESE("vi", "Tiếng Việt"),
    CHINESE("zh", "简体中文");

    fun translatedName(display: Locale): String =
        Locale.forLanguageTag(tag).getDisplayLanguage(display).replaceFirstChar { it.titlecase(display) }

    fun matches(query: String, display: Locale, systemLabel: String = ""): Boolean {
        val needle = normalize(query)
        if (needle.isEmpty()) return true
        if (this == SYSTEM) return normalize(systemLabel).contains(needle)
        return listOf(nativeName, translatedName(display), translatedName(Locale.ENGLISH), tag)
            .any { normalize(it).contains(needle) }
    }

    companion object {
        fun fromTag(tag: String?): Language {
            val code = tag?.substringBefore('-')?.substringBefore('_')
            return entries.firstOrNull { it.tag.equals(code, ignoreCase = true) } ?: SYSTEM
        }

        private val accents = Regex("\\p{M}+")
        private fun normalize(text: String) =
            Normalizer.normalize(text.trim().lowercase(Locale.ROOT), Normalizer.Form.NFD)
                .replace(accents, "").replace('đ', 'd')
    }
}
