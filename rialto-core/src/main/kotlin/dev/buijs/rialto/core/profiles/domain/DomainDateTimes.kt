/**
 * Copyright (c) 2021 - 2026 Buijs Software
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on
 * an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */

package dev.buijs.rialto.core.profiles.domain

import dev.buijs.rialto.core.model.api.TypeExpression.Scalar
import dev.buijs.rialto.core.utilities.orBug
import java.math.BigInteger
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.zone.ZoneRulesProvider

/**
 * Checks whether a text is a value of a date or time type, as generated code does (K2.13).
 *
 * A text may have the form that generated code writes, or another form that rialto-spec lists as readable. Its value
 * must be one that every platform can hold (K2.14).
 *
 * The zone name of a `zonedDateTime` must exist in the time zone database of the JVM, and its offset must fit that zone
 * (K2.15).
 */
internal object DomainDateTimes {
    /** For each date and time scalar, a function that checks whether a text is a value of it. */
    val READERS: Map<String, (String) -> Boolean> =
        mapOf(
            Scalar.DATE to { it.reads(DATE) { match -> date(match) != null } },
            Scalar.LOCAL_TIME to { it.reads(TIME) { match -> time(match) != null } },
            Scalar.LOCAL_DATE_TIME to { it.reads(LOCAL_DATE_TIME) { match -> dateTime(match) != null } },
            Scalar.INSTANT to { it.reads(OFFSET_DATE_TIME) { match -> fits(match) != null } },
            Scalar.OFFSET_DATE_TIME to { it.reads(OFFSET_DATE_TIME) { match -> fits(match) != null } },
            Scalar.ZONED_DATE_TIME to { it.reads(ZONED_DATE_TIME, ::zoned) },
            Scalar.DURATION to { it.reads(DURATION, ::duration) },
            Scalar.PERIOD to { it.reads(PERIOD, ::period) },
        )

    private const val DATE_FORM = "(?<year>[0-9]{4})-(?<month>[0-9]{2})-(?<day>[0-9]{2})"
    private const val TIME_FORM =
        "(?<hour>[0-9]{2}):(?<minute>[0-9]{2})(?::(?<second>[0-9]{2})(?:\\.(?<fraction>[0-9]{1,9}))?)?"
    private const val OFFSET_FORM = "(?<offset>[Zz]|[+-][0-9]{2}:[0-9]{2})"

    private val DATE = Regex(DATE_FORM)
    private val TIME = Regex(TIME_FORM)
    private val LOCAL_DATE_TIME = Regex("$DATE_FORM[Tt]$TIME_FORM")
    private val OFFSET_DATE_TIME = Regex("$DATE_FORM[Tt]$TIME_FORM$OFFSET_FORM")
    private val ZONED_DATE_TIME = Regex("$DATE_FORM[Tt]$TIME_FORM$OFFSET_FORM(?<suffixes>(?:\\[[^\\[\\]]*])*)")
    private val SUFFIX = Regex("\\[([^\\[\\]]*)]")
    private val NUMERIC_OFFSET = Regex("(?:UTC|GMT|UT)?(?<offset>[+-][0-9]{2}:[0-9]{2})")

    /** The pattern of one part of a zone name, where slashes separate the parts. A part cannot be `.` or `..`. */
    private const val ZONE_PART = "(?!\\.{1,2}(?:/|\\z))[A-Za-z._][A-Za-z0-9._+-]*"
    private val ZONE_NAME = Regex("$ZONE_PART(?:/$ZONE_PART)*")
    private val TAG = Regex("([a-z_][a-z0-9_-]*)=([A-Za-z0-9]+(?:-[A-Za-z0-9]+)*)")
    private val DURATION =
        Regex(
            "(?<sign>-?)P" + part("days", "D") +
                "(?<clock>T" + part("hours", "H") + part("minutes", "M") +
                "(?:(?<secondsSign>-?)(?<seconds>[0-9]+)(?:\\.(?<fraction>[0-9]{1,9}))?S)?)?",
        )
    private val PERIOD =
        Regex("(?<sign>-?)P" + part("years", "Y") + part("months", "M") + part("weeks", "W") + part("days", "D"))

    /** The first and last second of the years 0001 to 9999 in UTC, which every platform holds (K2.14). */
    private val FIRST_SECOND = LocalDateTime.of(1, 1, 1, 0, 0).toEpochSecond(ZoneOffset.UTC)
    private val LAST_SECOND = LocalDateTime.of(9999, 12, 31, 23, 59, 59).toEpochSecond(ZoneOffset.UTC)
    private val YEARS_IN_UTC = FIRST_SECOND..LAST_SECOND

    /** The largest offset from UTC in either direction, which is 14 hours (K2.14). */
    private const val MAX_OFFSET_MINUTES = 14 * 60

    /** The largest `duration` in nanoseconds, 2^63 − 1, and the largest part of a `period`, 2^31 − 1 (K2.14). */
    private val MAX_DURATION_NANOS = BigInteger.valueOf(Long.MAX_VALUE)
    private val MAX_PERIOD_PART = BigInteger.valueOf(Int.MAX_VALUE.toLong())

    /**
     * The parts of a `duration` with their length in seconds, and the parts of a `period`.
     *
     * Each part has the name of its group in the pattern.
     */
    private val DURATION_UNITS = mapOf("days" to 86_400L, "hours" to 3_600L, "minutes" to 60L, "seconds" to 1L)
    private val PERIOD_PARTS = listOf("years", "months", "weeks", "days")
    private val NANOS_PER_SECOND = BigInteger.valueOf(1_000_000_000)

    /** The key of the calendar tag, and the only calendar that is accepted (K2.13). */
    private const val CALENDAR_KEY = "u-ca"
    private const val ISO_CALENDAR = "iso8601"

    /**
     * Returns the pattern of an optional part of a duration or a period.
     *
     * The digits are in the group [name], and the sign is in the group with `Sign` after that name. The part ends in
     * its [unit].
     */
    private fun part(
        name: String,
        unit: String,
    ): String = "(?:(?<${name}Sign>-?)(?<$name>[0-9]+)$unit)?"

    /** Checks whether this whole text matches [form] and [value] accepts the match. */
    private fun String.reads(
        form: Regex,
        value: (MatchResult) -> Boolean,
    ): Boolean = form.matchEntire(this)?.let(value) ?: false

    /** Returns the text of the group [name], or null when the match has no such part. */
    private fun MatchResult.text(name: String): String? = groups[name]?.value

    /** Returns the text of the group [name], which is part of this match. */
    private fun MatchResult.required(name: String): String = text(name).orBug("The match has no group '$name'")

    /** Returns the number of the group [name], or 0 when the match has no such part. */
    private fun MatchResult.number(name: String): Int = text(name)?.toInt() ?: 0

    /** Returns the nanoseconds of the group `fraction`, or 0 when the match has no fraction. */
    private fun MatchResult.nanos(): Int = text("fraction")?.padEnd(9, '0')?.toInt() ?: 0

    /**
     * Returns the date of [match], or null when that day does not exist.
     *
     * The year must lie in 0001 to 9999 of the proleptic Gregorian calendar.
     */
    private fun date(match: MatchResult): LocalDate? {
        val year = match.number("year")
        val (month, day) = match.number("month") to match.number("day")
        return if (year < 1) null else valid { LocalDate.of(year, month, day) }
    }

    /**
     * Returns the time of [match], or null when it does not exist.
     *
     * The hour is at most 23, and the minute and second are at most 59.
     */
    private fun time(match: MatchResult): LocalTime? =
        valid {
            LocalTime.of(match.number("hour"), match.number("minute"), match.number("second"), match.nanos())
        }

    /** Returns the date and time of [match], or null when either does not exist. */
    private fun dateTime(match: MatchResult): LocalDateTime? {
        val date = date(match) ?: return null
        return time(match)?.let { LocalDateTime.of(date, it) }
    }

    /**
     * Returns the offset of [match], or null when it is out of range.
     *
     * An offset is `Z` or `±HH:MM`, with at most 59 minutes and at most 14 hours in total. The offset `-00:00` is read
     * as UTC.
     */
    private fun offset(match: MatchResult): ZoneOffset? {
        val text = match.required("offset")
        if (text.equals("Z", ignoreCase = true)) {
            return ZoneOffset.UTC
        }

        val hours = text.substring(1, 3).toInt()
        val minutes = text.substring(4, 6).toInt()
        val total = hours * 60 + minutes
        if (minutes > 59 || total > MAX_OFFSET_MINUTES) {
            return null
        }

        return ZoneOffset.ofTotalSeconds((if (text[0] == '-') -total else total) * 60)
    }

    /** Checks whether [dateTime] at [offset] lies within the years 0001 to 9999 in UTC (K2.14). */
    private fun inYears(
        dateTime: LocalDateTime,
        offset: ZoneOffset,
    ): Boolean = dateTime.toEpochSecond(offset) in YEARS_IN_UTC

    /**
     * Returns the local date and time of [match] with its offset, or null when they are not valid.
     *
     * Both must exist, and the moment must lie within the years 0001 to 9999 in UTC (K2.14).
     */
    private fun fits(match: MatchResult): Pair<LocalDateTime, ZoneOffset>? {
        val dateTime = dateTime(match) ?: return null
        val offset = offset(match) ?: return null
        return (dateTime to offset).takeIf { inYears(dateTime, offset) }
    }

    /**
     * Checks whether [match] is a valid `zonedDateTime` (K2.13, K2.15).
     *
     * The text is a date and time with an offset. A zone may follow, and suffix tags may follow the zone. Tags without
     * a zone are rejected.
     */
    private fun zoned(match: MatchResult): Boolean {
        val (dateTime, offset) = fits(match) ?: return false
        val suffixes = SUFFIX.findAll(match.required("suffixes")).map { it.groupValues[1] }.toList()
        if (suffixes.isEmpty()) {
            return true
        }

        return zone(suffixes.first().removePrefix("!"), dateTime, offset) && suffixes.drop(1).all(::tag)
    }

    /**
     * Checks whether [zone] fits the local date and time [dateTime] at [offset] (K2.15).
     *
     * A zone has one of two forms:
     * - A fixed offset such as `+02:00` must equal [offset]. The prefix `UTC`, `GMT` or `UT` is allowed.
     * - A name such as `Europe/Amsterdam` must exist in the time zone database. The zone must use [offset] at
     *   [dateTime].
     */
    private fun zone(
        zone: String,
        dateTime: LocalDateTime,
        offset: ZoneOffset,
    ): Boolean {
        NUMERIC_OFFSET.matchEntire(zone)?.let { return offset(it) == offset }
        if (!ZONE_NAME.matches(zone)) {
            return false
        }

        // K2.15: the database decides which names exist; a zone is never corrected to fit the offset.
        if (zone !in ZoneRulesProvider.getAvailableZoneIds()) {
            return false
        }

        return ZoneRulesProvider.getRules(zone, false).isValidOffset(dateTime, offset)
    }

    /**
     * Checks whether the suffix tag [suffix] is accepted.
     *
     * A `!` at the start marks a tag as critical. The calendar tag must be `u-ca=iso8601`, critical or not. Any other
     * tag is accepted only when it is not critical.
     */
    private fun tag(suffix: String): Boolean {
        val critical = suffix.startsWith('!')
        val match = TAG.matchEntire(suffix.removePrefix("!")) ?: return false
        val (key, value) = match.destructured
        return if (key == CALENDAR_KEY) value == ISO_CALENDAR else !critical
    }

    /**
     * Checks whether [match] is a valid `duration`.
     *
     * A duration has at least one part, and at least one part after a `T`. All parts have the same sign, see [oneSign].
     * The length is at most 2^63 − 1 nanoseconds in either direction.
     */
    private fun duration(match: MatchResult): Boolean {
        val parts = DURATION_UNITS.filterKeys { match.text(it) != null }
        // A `T` with no hours, minutes or seconds after it.
        val emptyClock = match.text("clock") != null && parts.keys.all { it == "days" }
        if (parts.isEmpty() || emptyClock) {
            return false
        }

        if (!oneSign(match, parts.keys)) {
            return false
        }

        val seconds = parts.entries.sumOf { (name, unit) -> match.required(name).toBigInteger() * unit.toBigInteger() }
        val nanos = BigInteger.valueOf(match.nanos().toLong())
        return seconds * NANOS_PER_SECOND + nanos <= MAX_DURATION_NANOS
    }

    /**
     * Checks whether [match] is a valid `period`.
     *
     * A period has at least one part, and all parts have the same sign, see [oneSign]. Weeks are added to the days as
     * seven days each. The years, the months and the total days are each at most 2^31 − 1 in either direction.
     */
    private fun period(match: MatchResult): Boolean {
        val present = PERIOD_PARTS.filter { match.text(it) != null }
        if (present.isEmpty() || !oneSign(match, present)) {
            return false
        }

        fun part(name: String): BigInteger = match.text(name)?.let(::BigInteger) ?: BigInteger.ZERO
        val days = part("weeks") * BigInteger.valueOf(7) + part("days")
        return listOf(part("years"), part("months"), days).all { it <= MAX_PERIOD_PART }
    }

    /**
     * Checks whether all [parts] of the duration or period in [match] have the same sign.
     *
     * A `-` before the `P` applies to all parts, so no part may then have its own `-`. Without it, either every part
     * has a `-` or none has. For example: `-P1DT2H` and `P-1DT-2H` are valid, but `P-1DT2H` is not.
     */
    private fun oneSign(
        match: MatchResult,
        parts: Collection<String>,
    ): Boolean {
        val signs = parts.map { match.required("${it}Sign") }.distinct()
        return if (match.required("sign").isEmpty()) signs.size == 1 else signs == listOf("")
    }

    /** Returns the value that [create] makes, or null when that date or time does not exist, such as 2026-02-30. */
    private inline fun <T> valid(create: () -> T): T? =
        try {
            create()
        } catch (_: DateTimeException) {
            null
        }
}
