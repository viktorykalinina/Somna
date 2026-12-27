package app.somna.i18n

import android.text.format.DateFormat
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Use the locale's ordering and punctuation without changing compact chart labels. */
internal fun displayDateFormatter(pattern: String, locale: Locale): DateTimeFormatter {
    val format = if (('M' in pattern && pattern != "dd.MM") || pattern == "LLLL yyyy") {
        val skeleton = pattern.filter(Char::isLetter).replace("yyyy", "y")
        DateFormat.getBestDateTimePattern(locale, skeleton)
    } else pattern
    return DateTimeFormatter.ofPattern(format, locale)
}
