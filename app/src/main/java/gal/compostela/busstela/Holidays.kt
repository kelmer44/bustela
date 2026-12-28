package gal.compostela.busstela

import java.time.LocalDate
import java.time.Month

enum class HolidayPeriod { CHRISTMAS, EASTER, HOLIDAY }

// fixed holidays in Santiago; 24 and 31 December fall inside Christmas
private val fixed = setOf("01-01", "01-06", "05-01", "05-17", "07-25", "08-15", "10-12", "11-01", "12-06", "12-08", "12-25")

/** Easter Sunday (anonymous Gregorian algorithm). */
fun easter(year: Int): LocalDate {
    val a = year % 19
    val b = year / 100
    val c = year % 100
    val h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
    val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
    val m = (a + 11 * h + 22 * l) / 451
    return LocalDate.of(year, (h + l - 7 * m + 114) / 31, (h + l - 7 * m + 114) % 31 + 1)
}

private fun isHoliday(date: LocalDate): Boolean {
    val ascension = easter(date.year).plusDays(39) // a local holiday in Santiago
    return "%02d-%02d".format(date.monthValue, date.dayOfMonth) in fixed || date == ascension
}

/** The period to warn about on [date], if any: the timetable service gives normal times on special days. */
fun holidayPeriod(date: LocalDate): HolidayPeriod? {
    val easter = easter(date.year)
    return when {
        date.month == Month.DECEMBER && date.dayOfMonth >= 23 || date.month == Month.JANUARY && date.dayOfMonth <= 6 -> HolidayPeriod.CHRISTMAS
        date >= easter.minusDays(7) && date <= easter.plusDays(1) -> HolidayPeriod.EASTER
        isHoliday(date) || isHoliday(date.plusDays(1)) -> HolidayPeriod.HOLIDAY
        else -> null
    }
}
