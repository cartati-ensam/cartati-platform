package com.cartati.common.time;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DateTimesTest {

    @Test
    void format_is_iso_8601_utc_with_z() {
        assertEquals("2027-01-15T10:00:00Z", DateTimes.format(Instant.parse("2027-01-15T10:00:00Z")));
        assertEquals("2027-01-15T10:00:00.123Z", DateTimes.format(Instant.parse("2027-01-15T10:00:00.123Z")));
    }

    @Test
    void parse_converts_an_offset_to_utc() {
        assertEquals(Instant.parse("2027-01-15T10:00:00Z"), DateTimes.parse("2027-01-15T11:00:00+01:00"));
        assertEquals(Instant.parse("2027-01-15T10:00:00Z"), DateTimes.parse("2027-01-15T10:00:00Z"));
    }

    @Test
    void parse_refuses_a_date_without_zone() {
        assertThrows(DateTimeParseException.class, () -> DateTimes.parse("2027-01-15T10:00:00"));
    }

    @Test
    void now_uses_the_given_clock_in_utc() {
        Clock fixed = Clock.fixed(Instant.parse("2027-01-15T10:00:00.123456Z"), ZoneId.of("Africa/Casablanca"));
        assertEquals(Instant.parse("2027-01-15T10:00:00.123Z"), DateTimes.now(fixed));
    }

    @Test
    void utc_date_of_a_late_evening_payment() {
        // 23:30 in Casablanca (UTC+1) on the 15th = 22:30 UTC on the 15th
        assertEquals(LocalDate.of(2027, 1, 15), DateTimes.utcDate(DateTimes.parse("2027-01-15T23:30:00+01:00")));
        // 00:30 in Casablanca on the 16th = 23:30 UTC on the 15th
        assertEquals(LocalDate.of(2027, 1, 15), DateTimes.utcDate(DateTimes.parse("2027-01-16T00:30:00+01:00")));
    }

    @Test
    void day_bounds_for_queries() {
        LocalDate day = LocalDate.of(2027, 1, 15);
        assertEquals(Instant.parse("2027-01-15T00:00:00Z"), DateTimes.startOfDay(day));
        assertEquals(Instant.parse("2027-01-16T00:00:00Z"), DateTimes.endOfDayExclusive(day));
    }
}
