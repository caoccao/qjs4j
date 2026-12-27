package com.caoccao.qjs4j.core.intl.date;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The names of time zones in the texts of {@code Date}, which are only for the time zone of the computer in scripts.
 * The expected names are those of V8 in a process with the time zone.
 */
public class DateZoneNamesTest {
    @Test
    public void testCurrentNames() {
        assertNames("Europe/Berlin", "Central European Standard Time", "Central European Summer Time");
        assertNames("America/New_York", "Eastern Standard Time", "Eastern Daylight Time");
        assertNames("Asia/Kolkata", "India Standard Time", "India Standard Time");
        assertNames("UTC", "Coordinated Universal Time", "Coordinated Universal Time");
        assertNames("GMT", "Greenwich Mean Time", "Greenwich Mean Time");
        assertNames("Etc/GMT+3", "GMT-03:00", "GMT-03:00");
        // The country moved to another time in 2016, and has the new names for all dates.
        assertNames("Europe/Istanbul", "Türkiye Standard Time", "Türkiye Summer Time");
        assertNames("Asia/Hong_Kong", "Hong Kong Standard Time", "Hong Kong Standard Time");
    }

    @Test
    public void testDifferencesToUtc() {
        // These have no names today. Their standard time has become what the summer time was.
        assertNames("Asia/Damascus", "GMT+03:00", "GMT+03:00");
        assertNames("Asia/Amman", "GMT+03:00", "GMT+03:00");
        // The summer time is two hours ahead of the standard time.
        assertNames("Antarctica/Troll", "Greenwich Mean Time", "GMT+02:00");
        assertNames("Europe/London", "GMT+00:00", "British Summer Time");
        assertNames("Europe/Dublin", "GMT+00:00", "Irish Standard Time");
    }

    private static void assertNames(String zone, String winter, String summer) {
        assertThat(DateZoneNames.currentName(ZoneId.of(zone), Instant.parse("2010-01-15T12:00:00Z"))).as(zone)
                .isEqualTo(winter);
        assertThat(DateZoneNames.currentName(ZoneId.of(zone), Instant.parse("2010-07-15T12:00:00Z"))).as(zone)
                .isEqualTo(summer);
    }
}
