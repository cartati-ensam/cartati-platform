package com.cartati.common.time;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * Dates of CARTATI: ISO 8601, always UTC (cahier §5.9), e.g. {@code 2027-01-15T10:00:00Z}.
 *
 * <p>Store and exchange {@link Instant}s. Convert to the local time only on screens.
 * Pass a {@link Clock} in services so tests can fix "now".
 */
public final class DateTimes {

    public static final ZoneOffset UTC = ZoneOffset.UTC;

    /** Always ends with "Z"; milliseconds only when they are not zero. */
    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_INSTANT;

    private DateTimes() {
    }

    /** Now in UTC, truncated to milliseconds (what PostgreSQL and JSON keep stable). */
    public static Instant now(Clock clock) {
        return Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }

    public static Instant now() {
        return now(Clock.systemUTC());
    }

    /** {@code 2027-01-15T10:00:00Z}. */
    public static String format(Instant instant) {
        return ISO.format(Objects.requireNonNull(instant, "instant"));
    }

    /**
     * Parses an ISO 8601 date-time WITH an offset ("Z" or "+01:00") and returns it in UTC.
     * A date-time without offset ("2027-01-15T10:00:00") is refused: its zone is unknown.
     *
     * @throws DateTimeParseException if the text is not ISO 8601 with an offset
     */
    public static Instant parse(String text) {
        Objects.requireNonNull(text, "text");
        return OffsetDateTime.parse(text).toInstant();
    }

    /** The UTC day of an instant: the business date of the clearing file and of reconciliation. */
    public static LocalDate utcDate(Instant instant) {
        return Objects.requireNonNull(instant, "instant").atOffset(UTC).toLocalDate();
    }

    /** First instant of a UTC day (inclusive). */
    public static Instant startOfDay(LocalDate day) {
        return day.atStartOfDay().toInstant(UTC);
    }

    /** First instant of the next UTC day (exclusive): query with {@code >= start AND < end}. */
    public static Instant endOfDayExclusive(LocalDate day) {
        return startOfDay(day.plusDays(1));
    }
}
