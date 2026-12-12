package pt.ipt.mystreaks.utils

import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale

object DateHelper {

    private fun dateFormatter(): DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.getDefault())

    private fun dateTimeFormatter(): DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", Locale.getDefault())

    private fun shortDateFormatter(): DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd MMM", Locale.getDefault())

    fun toLocalDate(millis: Long): LocalDate {
        return Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()
    }

    fun startOfDayMillis(millis: Long = System.currentTimeMillis()): Long {
        return toLocalDate(millis).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    fun startOfDayMillis(date: LocalDate): Long {
        return date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    fun endOfDayMillis(date: LocalDate): Long {
        return date.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1L
    }

    fun endOfDayMillis(millis: Long = System.currentTimeMillis()): Long {
        return endOfDayMillis(toLocalDate(millis))
    }

    fun formatDate(millis: Long): String {
        return toLocalDate(millis).format(dateFormatter())
    }

    fun formatDateTime(millis: Long): String {
        return Instant.ofEpochMilli(millis)
            .atZone(ZoneId.systemDefault())
            .format(dateTimeFormatter())
    }

    fun formatRelative(millis: Long): String {
        val targetDate = toLocalDate(millis)
        val today = LocalDate.now()
        val daysDiff = ChronoUnit.DAYS.between(today, targetDate)
        val lang = Locale.getDefault().language.lowercase(Locale.ROOT)

        return when (daysDiff) {
            0L -> when (lang) {
                "en" -> "Today"
                "es" -> "Hoy"
                "de" -> "Heute"
                "it" -> "Oggi"
                "tr" -> "Bugün"
                else -> "Hoje"
            }
            1L -> when (lang) {
                "en" -> "Tomorrow"
                "es" -> "Mañana"
                "de" -> "Morgen"
                "it" -> "Domani"
                "tr" -> "Yarın"
                else -> "Amanhã"
            }
            -1L -> when (lang) {
                "en" -> "Yesterday"
                "es" -> "Ayer"
                "de" -> "Gestern"
                "it" -> "Ieri"
                "tr" -> "Dün"
                else -> "Ontem"
            }
            in 2L..6L -> when (lang) {
                "en" -> "In $daysDiff days"
                "es" -> "En $daysDiff días"
                "de" -> "In $daysDiff Tagen"
                "it" -> "Tra $daysDiff giorni"
                "tr" -> "$daysDiff gün içinde"
                else -> "Em $daysDiff dias"
            }
            in -6L..-2L -> when (lang) {
                "en" -> "${-daysDiff} days ago"
                "es" -> "Hace ${-daysDiff} días"
                "de" -> "Vor ${-daysDiff} Tagen"
                "it" -> "${-daysDiff} giorni fa"
                "tr" -> "${-daysDiff} gün önce"
                else -> "Há ${-daysDiff} dias"
            }
            else -> targetDate.format(shortDateFormatter())
        }
    }

    fun isToday(millis: Long): Boolean {
        return toLocalDate(millis) == LocalDate.now()
    }
}
