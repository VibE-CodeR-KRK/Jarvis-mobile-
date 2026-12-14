package com.example.memory

import java.util.Calendar
import java.util.Locale

/**
 * Lightweight calendar date avoiding java.time API 26+ requirement (project minSdk is 24).
 */
data class SimpleDate(
    val year: Int,
    val month: Int,
    val day: Int,
) {
    fun toIsoString(): String = String.format(Locale.US, "%04d-%02d-%02d", year, month, day)

    fun isValid(): Boolean {
        if (year !in 1900..2100 || month !in 1..12 || day !in 1..31) return false
        val maxDay = daysInMonth(year, month)
        return day <= maxDay
    }

    fun ageOn(today: SimpleDate): Int? {
        if (!isValid() || !today.isValid()) return null
        if (year > today.year) return null
        var years = today.year - year
        if (today.month < month || (today.month == month && today.day < day)) {
            years -= 1
        }
        return years.takeIf { it in 0..130 }
    }

    companion object {
        fun today(): SimpleDate {
            val cal = Calendar.getInstance()
            return SimpleDate(
                year = cal.get(Calendar.YEAR),
                month = cal.get(Calendar.MONTH) + 1,
                day = cal.get(Calendar.DAY_OF_MONTH),
            )
        }

        fun parseIsoOrNull(raw: String): SimpleDate? {
            val match = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$").matchEntire(raw.trim()) ?: return null
            val date = SimpleDate(
                year = match.groupValues[1].toIntOrNull() ?: return null,
                month = match.groupValues[2].toIntOrNull() ?: return null,
                day = match.groupValues[3].toIntOrNull() ?: return null,
            )
            return date.takeIf { it.isValid() }
        }

        fun daysInMonth(year: Int, month: Int): Int = when (month) {
            1, 3, 5, 7, 8, 10, 12 -> 31
            4, 6, 9, 11 -> 30
            2 -> if (isLeapYear(year)) 29 else 28
            else -> 0
        }

        private fun isLeapYear(year: Int): Boolean =
            (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)

        private val MONTH_NAMES = mapOf(
            "jan" to 1, "january" to 1,
            "feb" to 2, "february" to 2,
            "mar" to 3, "march" to 3,
            "apr" to 4, "april" to 4,
            "may" to 5,
            "jun" to 6, "june" to 6,
            "jul" to 7, "july" to 7,
            "aug" to 8, "august" to 8,
            "sep" to 9, "sept" to 9, "september" to 9,
            "oct" to 10, "october" to 10,
            "nov" to 11, "november" to 11,
            "dec" to 12, "december" to 12,
        )

        private val MONTH_DISPLAY = listOf(
            "", "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December",
        )

        fun monthNumber(name: String): Int? = MONTH_NAMES[name.lowercase(Locale.US)]

        fun formatMonthDay(month: Int, day: Int): String =
            if (month in 1..12) "${MONTH_DISPLAY[month]} $day" else "$month-$day"
    }
}
