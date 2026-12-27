/*
 * Copyright (c) 2026-2027. caoccao.com Sam Cao
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.caoccao.qjs4j.core.intl.date;

import com.caoccao.qjs4j.core.intl.IntlNumberingSystem;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.zone.ZoneRules;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.LongStream;

/**
 * The names of time zones. The long ones are those of Java. A short name such as PST is only for the few languages that
 * have it in CLDR; in all others the difference to UTC takes its place.
 */
final class DateZoneNames {
    private static final Map<String, String> ALIASES = new HashMap<>();
    private static final Set<String> BRITISH_AND_IRISH_ZONES = Set.of("Europe/Dublin", "Europe/Guernsey",
            "Europe/Isle_of_Man", "Europe/Jersey", "Europe/London");
    /** The number of days before and after a date that count as the time around it. */
    private static final long DAYLIGHT_SAVINGS_RANGE = 184;
    private static final String GREENWICH = "GMT";
    private static final String GREENWICH_TIME = "Etc/GMT";
    private static final Map<String, Period[]> META_ZONES = new HashMap<>();
    /** In place of a name that a locale does not take from the one it inherits from. */
    private static final String NO_NAME = "\u2205\u2205\u2205";
    /**
     * The regions of the time zones that have the name of their region. It is empty for those with the name of a city.
     */
    private static final Map<String, String> REGIONS = new HashMap<>();
    private static final String UNIVERSAL_TIME = "Etc/UTC";
    static {
        for (String line : DateFormatData.ZONE_ALIASES) {
            int separator = line.indexOf('\t');
            for (String alias : line.substring(separator + 1).split(" ")) {
                ALIASES.put(alias, line.substring(0, separator));
            }
        }
        for (String line : DateFormatData.ZONE_REGIONS) {
            String[] fields = line.split(" ");
            for (int index = 1; index < fields.length; index++) {
                REGIONS.put(fields[index], index == 1 ? fields[0] : "");
            }
        }
        for (String line : DateFormatData.META_ZONES) {
            String[] fields = line.split("\t");
            Period[] periods = new Period[fields.length - 1];
            for (int index = 0; index < periods.length; index++) {
                String[] parts = fields[index].split("=");
                periods[index] = parts.length == 1
                        ? new Period(parts[0], Instant.EPOCH, Instant.MAX)
                        : new Period(parts[0], LocalDateTime.parse(parts[1]).toInstant(ZoneOffset.UTC),
                                LocalDateTime.parse(parts[2]).toInstant(ZoneOffset.UTC));
            }
            for (String zone : fields[fields.length - 1].split(" ")) {
                META_ZONES.put(zone, periods);
            }
        }
    }
    private final Map<String, DateTimeFormatter> formatters = new ConcurrentHashMap<>();
    private final Locale locale;
    private final String numberingSystem;

    private final DateTexts texts;

    DateZoneNames(Locale locale, DateTexts texts, String numberingSystem) {
        this.locale = locale;
        this.texts = texts;
        this.numberingSystem = numberingSystem;
    }

    private String digits(int value, int width) {
        return IntlNumberingSystem.localize((width == 2 && value < 10 ? "0" : "") + value, numberingSystem);
    }

    /** The name that does not depend on the date, such as Eastern Time, or else one like Germany Time. */
    private String genericName(ZonedDateTime dateTime, boolean shortName) {
        String zone = canonicalId(dateTime);
        String name = null;
        // Without daylight saving time in the months around the date, the standard time is the only one.
        boolean standard = !hasDaylightSavings(dateTime);
        if (zone.equals(UNIVERSAL_TIME)) {
            return null;
        }
        if (shortName) {
            name = shortName(dateTime, standard ? "ss" : "sg");
        } else if (metaZone(dateTime) != null) {
            name = javaName(dateTime, standard ? "zzzz" : "vvvv");
        }
        String region = REGIONS.get(zone);
        if (name == null && region != null) {
            String place = region.isEmpty()
                    ? zone.substring(zone.lastIndexOf('/') + 1).replace('_', ' ')
                    : new Locale.Builder().setRegion(region).build().getDisplayCountry(locale);
            name = DatePattern.join(texts.find("zones/regionFormat"), place);
        }
        return name;
    }

    /** The name that Java has, or null. */
    private String javaName(ZonedDateTime dateTime, String letters) {
        String name = formatters.computeIfAbsent(letters, pattern -> DateTimeFormatter.ofPattern(pattern, locale))
                .format(dateTime);
        return isMissing(name, dateTime) ? null : name;
    }

    /**
     * The name of the time zone of a date.
     *
     * @param dateTime
     *            the date
     * @param field
     *            z for a name, v for one that does not depend on the date, or O for the difference to UTC
     * @param width
     *            4 for the long name, or else 1
     * @return the name
     */
    String name(ZonedDateTime dateTime, char field, int width) {
        boolean shortName = width < 4;
        // An offset with seconds is a local mean time, which is from before every name that the zone has.
        if (field == 'O' || field == 'z' && dateTime.getOffset().getTotalSeconds() % 60 != 0) {
            return offset(dateTime, shortName);
        }
        if (dateTime.getZone() instanceof ZoneOffset zone) {
            if (zone.getTotalSeconds() != 0) {
                return offset(dateTime, shortName);
            }
            dateTime = dateTime.withZoneSameInstant(ZoneId.of(GREENWICH));
        } else if (canonicalId(dateTime).equals(GREENWICH_TIME)) {
            // Only a difference of zero is Greenwich Mean Time. For V8 a time zone with that name is UTC.
            dateTime = dateTime.withZoneSameInstant(ZoneId.of(UNIVERSAL_TIME));
        }
        String name;
        if (field == 'v') {
            name = genericName(dateTime, shortName);
        } else if (shortName) {
            name = shortName(dateTime,
                    dateTime.getZone().getRules().isDaylightSavings(dateTime.toInstant()) ? "sd" : "ss");
        } else {
            name = hasLongName(dateTime) ? javaName(dateTime, "zzzz") : null;
        }
        return name == null ? offset(dateTime, shortName) : name;
    }

    /** The difference to UTC, such as GMT+1 or GMT+01:00. */
    private String offset(ZonedDateTime dateTime, boolean shortName) {
        int seconds = dateTime.getOffset().getTotalSeconds();
        String[] formats = texts.find("zones/hourFormat").split(";");
        String format = formats[seconds < 0 ? 1 : 0];
        int hours = format.indexOf('H');
        int minutes = format.indexOf("mm");
        int value = Math.abs(seconds);
        StringBuilder text = new StringBuilder(format.substring(0, hours));
        text.append(digits(value / 3600, shortName ? 1 : 2));
        if (!shortName || value % 3600 != 0) {
            String separator = format.substring(format.lastIndexOf('H') + 1, minutes);
            text.append(separator).append(digits(value / 60 % 60, 2));
            if (value % 60 != 0) {
                text.append(separator).append(digits(value % 60, 2));
            }
            text.append(format.substring(minutes + 2));
        }
        return DatePattern.join(texts.find("zones/gmtFormat"), text.toString());
    }

    private String shortName(ZonedDateTime dateTime, String kind) {
        String zone = canonicalId(dateTime);
        String name = texts.find("zones/" + zone.replace('/', ':') + '/' + kind);
        if (name == null) {
            String metaZone = metaZone(dateTime);
            name = metaZone == null ? null : texts.find("zones/meta:" + metaZone + '/' + kind);
        }
        return NO_NAME.equals(name) ? null : name;
    }

    /** The name of the time zone in CLDR. */
    private static String canonicalId(ZonedDateTime dateTime) {
        String id = dateTime.getZone().getId();
        return ALIASES.getOrDefault(id, id);
    }

    private static boolean hasDaylightSavings(ZonedDateTime dateTime) {
        ZoneRules rules = dateTime.getZone().getRules();
        return LongStream.of(-DAYLIGHT_SAVINGS_RANGE, 0, DAYLIGHT_SAVINGS_RANGE)
                .anyMatch(days -> rules.isDaylightSavings(dateTime.plusDays(days).toInstant()));
    }

    /**
     * Whether CLDR has a long name for the time zone. Many time zones share theirs. Those of Britain and Ireland only
     * have a name of their own for the summer.
     */
    private static boolean hasLongName(ZonedDateTime dateTime) {
        String zone = canonicalId(dateTime);
        return zone.equals(UNIVERSAL_TIME) || metaZone(dateTime) != null || BRITISH_AND_IRISH_ZONES.contains(zone)
                && dateTime.getZone().getRules().isDaylightSavings(dateTime.toInstant());
    }

    /** Whether Java has made a name of the difference to UTC or of the name of a city, because the locale has none. */
    private static boolean isMissing(String name, ZonedDateTime dateTime) {
        String id = dateTime.getZone().getId();
        return name.startsWith("GMT+") || name.startsWith("GMT-") || name.endsWith("(+0)") || name.endsWith("(+1)")
                || name.equals(id) || name.equals(GREENWICH) && UNIVERSAL_TIME.equals(canonicalId(dateTime));
    }

    /**
     * The group of zones with the same names that a time zone is in at the time, or null. There are none before 1970.
     */
    private static String metaZone(ZonedDateTime dateTime) {
        Instant instant = dateTime.toInstant();
        for (Period period : META_ZONES.getOrDefault(canonicalId(dateTime), new Period[0])) {
            if (!instant.isBefore(period.start) && instant.isBefore(period.end)) {
                return period.metaZone;
            }
        }
        return null;
    }

    /**
     * The time that a time zone has the names of a group of zones.
     *
     * @param metaZone
     *            the group
     * @param start
     *            the first time
     * @param end
     *            the time after the last one
     */
    private record Period(String metaZone, Instant start, Instant end) {
    }
}
