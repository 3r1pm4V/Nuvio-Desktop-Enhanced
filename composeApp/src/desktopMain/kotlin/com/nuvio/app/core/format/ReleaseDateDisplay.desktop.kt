package com.nuvio.app.core.format

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val formatterCache = java.util.concurrent.ConcurrentHashMap<Triple<String, String, Boolean>, DateTimeFormatter>()

internal actual fun formatCalendarDate(
    isoDate: String,
    localeTag: String,
    includeYear: Boolean,
    abbreviatedMonth: Boolean,
): String {
    val formatter = formatterCache.computeIfAbsent(Triple(localeTag, if (includeYear) "y" else "n", abbreviatedMonth)) { (tag, yr, abbr) ->
        val locale = Locale.forLanguageTag(tag)
        val month = if (abbr) "MMM" else "MMMM"
        val pattern = if (yr == "y") "d $month yyyy" else "d $month"
        DateTimeFormatter.ofPattern(pattern, locale)
    }
    return formatter.format(LocalDate.parse(isoDate))
}
