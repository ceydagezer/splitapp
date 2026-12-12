package com.splitapp.finance

import com.splitapp.common.BadRequestException
import com.splitapp.common.TooManyAttemptsException
import java.time.Clock
import java.time.Duration
import java.time.LocalDate

// Catches typos like 2099 or 1900. Lists are sorted newest first, so an expense dated 2099 would
// otherwise sit at the top of the list forever.
internal fun requireSensibleDate(date: LocalDate, clock: Clock) {
    val today = LocalDate.now(clock)
    if (date.isBefore(today.minusYears(MAX_YEARS_BACK)) || date.isAfter(today.plusYears(1))) {
        throw BadRequestException("Date must be within the last $MAX_YEARS_BACK years and at most 1 year ahead")
    }
}

// Spam protection: a person adds at most MAX_RECORDS_PER_HOUR expenses (and as many payments) per hour.
// Generous for real use, but stops a script from filling a group with thousands of records.
internal fun requireUnderHourlyLimit(createdInLastHour: Long) {
    if (createdInLastHour >= MAX_RECORDS_PER_HOUR) throw TooManyAttemptsException()
}

internal val LIMIT_WINDOW: Duration = Duration.ofHours(1)
const val MAX_YEARS_BACK = 5L
const val MAX_RECORDS_PER_HOUR = 200
const val MAX_BILLS_PER_GROUP = 100
