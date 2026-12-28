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

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.Locale;

/**
 * The names of time zones, as TimeZoneFormat of ICU has them. A name such as Pacific Standard Time belongs to a group
 * of time zones. Without one, the name of a region or city or the difference to UTC takes its place, which is what most
 * languages have for short names.
 */
public final class DateZoneNames {
    /** The time before and after a date that counts as the time around it. */
    private static final Duration DAYLIGHT_SAVINGS_RANGE = Duration.ofDays(184);
    private static final String GREENWICH = "GMT";
    private static final String GREENWICH_TIME = "Etc/GMT";
    private static final String UNIVERSAL_TIME = "Etc/UTC";
    private final Locale locale;
    private final String numberingSystem;
    private final ZoneTexts texts;

    DateZoneNames(Locale locale, String numberingSystem) {
        this.locale = locale;
        this.numberingSystem = numberingSystem;
        texts = ZoneTexts.of(locale);
    }

    private String digits(int value, int width) {
        return IntlNumberingSystem.localize((width == 2 && value < 10 ? "0" : "") + value, numberingSystem);
    }

    private String format(String name) {
        return DateTexts.of(locale).find("zones/" + name);
    }

    /** The name that does not depend on the date, such as Eastern Time, or else one like Germany Time. */
    private String genericName(ZonedDateTime dateTime, String width) {
        String zone = ZoneGroups.canonicalId(dateTime.getZone());
        String name = texts.name(zone, width + 'g');
        String group = ZoneGroups.group(zone, dateTime.toInstant());
        if (name == null && group != null) {
            name = groupName(dateTime, zone, group, width);
        }
        String zoneRegion = ZoneGroups.region(zone);
        if (name == null && zoneRegion != null) {
            name = DatePattern.join(format("regionFormat"),
                    ZoneGroups.isMainZone(zone) ? texts.region(zoneRegion) : city(zone));
        }
        return name;
    }

    /** The name that a time zone has from its group, or null. */
    private String groupName(ZonedDateTime dateTime, String zone, String group, String width) {
        String name = texts.name(group, width + 'g');
        // Without summer time in the months around the date, the standard time is the only one.
        ZoneRules rules = dateTime.getZone().getRules();
        boolean summerTimeOfGroup = hasSummerTimeOf(rules, group, dateTime.toInstant());
        if (!summerTimeOfGroup && !hasDaylightSavings(rules, dateTime.toInstant())) {
            String standard = specificName(zone, group, width + 's');
            if (standard != null && !standard.equalsIgnoreCase(name)) {
                return standard;
            }
        }
        String reference = ZoneGroups.referenceZone(group, DateLocale.region(locale));
        if (name == null || zone.equals(reference) || hasTimeOf(dateTime, reference, summerTimeOfGroup)) {
            return name;
        }
        // The time is not the one that people expect from the name.
        String zoneRegion = ZoneGroups.region(zone);
        String place = zoneRegion != null && zone.equals(ZoneGroups.referenceZone(group, zoneRegion))
                ? texts.region(zoneRegion)
                : city(zone);
        return DatePattern.join(format("fallbackFormat"), place, name);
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
        int seconds = dateTime.getOffset().getTotalSeconds();
        if (dateTime.getZone() instanceof ZoneOffset) {
            if (seconds != 0) {
                return offset(seconds, shortName);
            }
            dateTime = dateTime.withZoneSameInstant(ZoneId.of(GREENWICH));
        } else if (ZoneGroups.canonicalId(dateTime.getZone()).equals(GREENWICH_TIME)) {
            // Only a difference of zero is Greenwich Mean Time. For V8 a time zone with that name is UTC.
            dateTime = dateTime.withZoneSameInstant(ZoneId.of(UNIVERSAL_TIME));
        }
        String kind = shortName ? "s" : "l";
        String name = null;
        if (field == 'v') {
            name = genericName(dateTime, kind);
        } else if (field == 'z') {
            Instant instant = dateTime.toInstant();
            String zone = ZoneGroups.canonicalId(dateTime.getZone());
            String group = ZoneGroups.group(zone, instant);
            ZoneRules rules = dateTime.getZone().getRules();
            name = specificName(zone, group,
                    kind + (isDaylightSavings(rules, instant) || hasSummerTimeOf(rules, group, instant) ? 'd' : 's'));
        }
        return name == null ? offset(seconds, shortName) : name;
    }

    /** The difference to UTC, such as GMT+1 or GMT+01:00. */
    private String offset(int seconds, boolean shortName) {
        String[] formats = format("hourFormat").split(";");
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
        return DatePattern.join(format("gmtFormat"), text.toString());
    }

    /** The name for the standard or for the summer time, the one of the time zone itself before that of its group. */
    private String specificName(String zone, String group, String kind) {
        String name = texts.name(zone, kind);
        return name == null && group != null ? texts.name(group, kind) : name;
    }

    /** The city that a time zone is named for. */
    private static String city(String zone) {
        return zone.substring(zone.lastIndexOf('/') + 1).replace('_', ' ');
    }

    /**
     * The name that {@code Date.prototype.toString} has for a time zone. As in V8, it is the one that the time zone has
     * today, whenever the date is.
     *
     * @param zone
     *            the time zone
     * @param instant
     *            the date, which decides between the standard time and the summer time
     * @return the long English name
     */
    public static String currentName(ZoneId zone, Instant instant) {
        DateZoneNames names = new DateZoneNames(Locale.US, null);
        String id = ZoneGroups.canonicalId(zone);
        ZoneRules rules = zone.getRules();
        boolean summer = isDaylightSavings(rules, instant);
        Instant now = Instant.now();
        String group = ZoneGroups.group(id, now);
        String name = names.specificName(id, group, summer || hasSummerTimeOf(rules, group, instant) ? "ld" : "ls");
        if (name != null) {
            return name;
        }
        int seconds = rules.getStandardOffset(now).getTotalSeconds();
        if (summer && hasDaylightSavings(rules, now)) {
            seconds += (int) rules.getDaylightSavings(instant).toSeconds();
        }
        return names.offset(seconds, false);
    }

    /** Whether it is summer time, or the summer time ended or begins within half a year. */
    private static boolean hasDaylightSavings(ZoneRules rules, Instant instant) {
        return isDaylightSavings(rules, instant)
                || hasDaylightSavings(rules, instant, rules.previousTransition(instant.plusNanos(1)),
                        instant.minus(DAYLIGHT_SAVINGS_RANGE))
                || hasDaylightSavings(rules, instant, rules.nextTransition(instant),
                        instant.plus(DAYLIGHT_SAVINGS_RANGE));
    }

    /**
     * Whether it is summer time before or after the nearest transition. When the standard time becomes what the summer
     * time was, there is no transition, but the two sides of the time until the next one or until the limit differ.
     */
    private static boolean hasDaylightSavings(ZoneRules rules, Instant instant, ZoneOffsetTransition transition,
            Instant limit) {
        Instant time = transition == null ? null : transition.getInstant();
        return time == null || Duration.between(instant, time).abs().compareTo(DAYLIGHT_SAVINGS_RANGE) >= 0
                ? isDaylightSavings(rules, limit)
                : isDaylightSavings(rules, time) || isDaylightSavings(rules, time.minusNanos(1));
    }

    /**
     * Whether the standard time of a time zone is the summer time of its group. The standard time of the group would be
     * the wrong name then: in Punta Arenas, it is the time of the Chilean summer all year round.
     */
    private static boolean hasSummerTimeOf(ZoneRules rules, String group, Instant instant) {
        if (group == null) {
            return false;
        }
        ZoneRules reference = ZoneId.of(ZoneGroups.referenceZone(group, "001")).getRules();
        int difference = rules.getStandardOffset(instant).getTotalSeconds()
                - reference.getStandardOffset(instant).getTotalSeconds();
        return difference > 0 && difference == reference.getDaylightSavings(nextSummer(reference, instant)).toSeconds();
    }

    /**
     * Whether another time zone has the same standard time and summer time when its clocks show the date.
     *
     * @param dateTime
     *            the date
     * @param zone
     *            the other time zone
     * @param summerTime
     *            whether the standard time of the date's zone counts as summer time, see {@link #hasSummerTimeOf}
     */
    private static boolean hasTimeOf(ZonedDateTime dateTime, String zone, boolean summerTime) {
        ZoneRules rules = ZoneId.of(zone).getRules();
        LocalDateTime local = dateTime.toLocalDateTime();
        ZoneOffsetTransition transition = rules.getTransition(local);
        Instant instant = transition == null
                ? local.toInstant(rules.getOffset(local))
                : transition.isOverlap() ? transition.getInstant() : transition.getInstant().minusNanos(1);
        return rules.getOffset(instant).equals(dateTime.getOffset()) && (summerTime || rules.getStandardOffset(instant)
                .equals(dateTime.getZone().getRules().getStandardOffset(dateTime.toInstant())));
    }

    /**
     * Whether it is summer time. A summer time without an end is the standard time: Java has one in Namibia since 2017,
     * when the country made its summer time the standard time.
     */
    private static boolean isDaylightSavings(ZoneRules rules, Instant instant) {
        return rules.isDaylightSavings(instant) && (rules.nextTransition(instant) != null
                || !rules.isDaylightSavings(instant.plus(DAYLIGHT_SAVINGS_RANGE.multipliedBy(200))));
    }

    /** A date with summer time within a year, or the date itself if there is none. */
    private static Instant nextSummer(ZoneRules rules, Instant instant) {
        ZoneOffsetTransition transition = rules.nextTransition(instant);
        return !rules.isDaylightSavings(instant) && transition != null
                && Duration.between(instant, transition.getInstant()).toDays() < 366
                        ? transition.getInstant()
                        : instant;
    }

    /**
     * The region that a time zone is in.
     *
     * @param zone
     *            the name of the time zone
     * @return the code of the region, or null if the time zone is in none, such as UTC
     */
    public static String region(String zone) {
        return ZoneGroups.region(ZoneGroups.canonicalId(zone));
    }
}
