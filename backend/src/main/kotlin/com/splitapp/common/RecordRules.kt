package com.splitapp.common

import org.springframework.data.domain.PageRequest
import java.time.Clock
import java.time.Duration
import java.time.LocalDate

// Rules shared by everything members add to a group (expenses, payments, tasks...).

// One page of a list, newest or most relevant first. `hasMore` says whether asking for page + 1 makes sense.
data class PageResponse<T>(val items: List<T>, val page: Int, val hasMore: Boolean)

const val MAX_PAGE_SIZE = 100

fun pageRequest(page: Int, size: Int): PageRequest =
    PageRequest.of(page.coerceAtLeast(0), size.coerceIn(1, MAX_PAGE_SIZE))

// Catches typos like 2099 or 1900. Lists are sorted by date, so a record dated 2099 would
// otherwise sit at the top (or the bottom) of the list forever.
fun requireSensibleDate(date: LocalDate, clock: Clock) {
    val today = LocalDate.now(clock)
    if (date.isBefore(today.minusYears(MAX_YEARS_BACK)) || date.isAfter(today.plusYears(1))) {
        throw BadRequestException("Date must be within the last $MAX_YEARS_BACK years and at most 1 year ahead")
    }
}

// Spam protection: a person adds at most MAX_RECORDS_PER_HOUR records of one kind per hour.
// Generous for real use, but stops a script from filling a group with thousands of records.
fun requireUnderHourlyLimit(createdInLastHour: Long) {
    if (createdInLastHour >= MAX_RECORDS_PER_HOUR) throw TooManyAttemptsException()
}

val LIMIT_WINDOW: Duration = Duration.ofHours(1)
const val MAX_YEARS_BACK = 5L
const val MAX_RECORDS_PER_HOUR = 200
