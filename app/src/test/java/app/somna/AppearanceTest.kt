package app.somna

import androidx.appcompat.app.AppCompatDelegate
import app.somna.i18n.UiText
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element

class AppearanceTest {
    private val res = File("src/main/res")
    private val placeholder = Regex("""%%|%\d+\$(?:\.\d+)?[dsf]""")

    private fun strings(folder: String): Map<String, String> {
        val values = mutableMapOf<String, String>()
        val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        res.resolve(folder).listFiles()!!.filter { it.extension == "xml" }.forEach { file ->
            val nodes = xml.parse(file).getElementsByTagName("string")
            repeat(nodes.length) {
                val node = nodes.item(it) as Element
                if (node.getAttribute("translatable") != "false") {
                    val key = node.getAttribute("name")
                    assertTrue(key, node.textContent.isNotBlank())
                    assertNull("Duplicate $key", values.put(key, node.textContent))
                }
            }
        }
        return values
    }

    @Test fun everyLanguageCoversTheSameMessagesAndFormatArguments() {
        val en = strings("values")
        assertEquals("en", en["format_language"])
        en.forEach { (key, value) -> assertFalse(key, value.any { it in 'А'..'я' }) }
        fun fields(text: String) = placeholder.findAll(text).map { it.value }.sorted().toList()
        Language.entries.filterNot { it == Language.SYSTEM || it == Language.ENGLISH }.forEach { language ->
            val localized = strings("values-${language.tag}")
            assertEquals(language.tag, en.keys, localized.keys)
            assertEquals(language.tag, localized["format_language"])
            en.forEach { (key, value) ->
                assertEquals("${language.tag} $key", fields(value), fields(localized.getValue(key)))
            }
        }
    }

    @Test fun launcherNameIsIndependentOfLanguage() {
        val style = res.resolve("values/style.xml").readText()
        assertTrue(style.contains("""<string name="app_name" translatable="false">Somna Free</string>"""))
        val locales = res.resolve("xml/locales_config.xml").readText()
        Language.entries.filterNot { it == Language.SYSTEM }.forEach {
            assertTrue(locales.contains("""android:name="${it.tag}""""))
        }
    }

    @Test fun localeSelectionAndFallback() {
        assertEquals(Language.RUSSIAN, Language.fromTag("ru-RU"))
        assertEquals(Language.ENGLISH, Language.fromTag("en-GB"))
        assertEquals(Language.SYSTEM, Language.fromTag(null))
        assertEquals(Language.GERMAN, Language.fromTag("de-AT"))
        assertEquals(Language.PORTUGUESE, Language.fromTag("pt_BR"))
        assertEquals(Language.CHINESE, Language.fromTag("zh-Hans-CN"))
        assertEquals(Language.SYSTEM, Language.fromTag("xx"))
        Language.entries.forEach { assertEquals(it, Language.fromTag(it.tag)) }
        assertEquals("", Language.SYSTEM.tag)
    }

    @Test fun languageSearchAcceptsNativeTranslatedAndUnaccentedNames() {
        val english = java.util.Locale.ENGLISH
        val russian = java.util.Locale.forLanguageTag("ru")
        assertTrue(Language.SPANISH.matches("  ESPANOL ", russian))
        assertTrue(Language.SPANISH.matches("испан", russian))
        assertTrue(Language.RUSSIAN.matches("русс", english))
        assertTrue(Language.VIETNAMESE.matches("tieng viet", english))
        assertTrue(Language.CHINESE.matches("中文", english))
        assertTrue(Language.FRENCH.matches("French", russian))
        assertFalse(Language.FRENCH.matches("Deutsch", russian))
        assertTrue(Language.entries.all { it.matches(" ", english) })
    }

    @Test fun explicitThemesAndSystemModeSurvivePreferenceRoundTrip() {
        ThemeMode.entries.forEach { assertEquals(it, ThemeMode.fromName(it.name)) }
        assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, ThemeMode.fromName(null).mode)
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromName("unknown"))
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES, ThemeMode.DARK.mode)
        assertEquals(AppCompatDelegate.MODE_NIGHT_NO, ThemeMode.LIGHT.mode)
    }

    @Test fun messagesKeepResourcesAndArgumentsUntilDisplayed() {
        val nested = UiText(R.string.exchange_self)
        val first = UiText(R.string.updated_at, nested)
        assertEquals(first, UiText(R.string.updated_at, UiText(R.string.exchange_self)))
        assertNotEquals(first, UiText(R.string.updated_at, "text"))
        assertNotEquals(first, UiText(R.string.last_sync, nested))
    }
}
