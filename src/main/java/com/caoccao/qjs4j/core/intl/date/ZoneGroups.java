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

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The groups of time zones with the same names, which CLDR calls meta zones, and the regions of the time zones. Time
 * zones have the names of CLDR here, such as Asia/Calcutta.
 */
final class ZoneGroups {
    private static final Map<String, String> ALIASES = new HashMap<>();
    /** The groups of each time zone, with the first time and the time after the last one unless they are for always. */
    private static final Map<String, String> GROUPS = new HashMap<>();
    /** The time zones that have the name of their region instead of the one of a city. */
    private static final Set<String> MAIN_ZONES = new HashSet<>();
    private static final Map<String, List<Period>> PERIODS = new ConcurrentHashMap<>();
    /** The time zones by their group, with a space and the region after it unless they are for all other regions. */
    private static final Map<String, String> REFERENCE_ZONES = new HashMap<>();
    private static final Map<String, String> REGIONS = new HashMap<>();
    static {
        for (String line : ZoneData.ALIASES) {
            int separator = line.indexOf('\t');
            for (String alias : line.substring(separator + 1).split(" ")) {
                ALIASES.put(alias, line.substring(0, separator));
            }
        }
        for (String line : ZoneData.META_ZONES) {
            int separator = line.lastIndexOf('\t');
            for (String zone : line.substring(separator + 1).split(" ")) {
                GROUPS.put(zone, line.substring(0, separator));
            }
        }
        for (String line : ZoneData.REFERENCE_ZONES) {
            String[] fields = line.split(" ");
            REFERENCE_ZONES.put(fields[0], fields[1]);
            for (int index = 2; index < fields.length; index++) {
                String[] parts = fields[index].split("=");
                REFERENCE_ZONES.put(fields[0] + ' ' + parts[0], parts[1]);
            }
        }
        for (String line : ZoneData.REGIONS) {
            String[] fields = line.split(" ");
            MAIN_ZONES.add(fields[1]);
            for (int index = 1; index < fields.length; index++) {
                REGIONS.put(fields[index], fields[0]);
            }
        }
    }

    private ZoneGroups() {
    }

    /** The name of a time zone in CLDR. */
    static String canonicalId(String id) {
        return ALIASES.getOrDefault(id, id);
    }

    static String canonicalId(ZoneId zone) {
        return canonicalId(zone.getId());
    }

    /**
     * The group that a time zone is in at a time.
     *
     * @param zone
     *            the time zone
     * @param instant
     *            the time
     * @return the group, or null; there are none before 1970
     */
    static String group(String zone, Instant instant) {
        String groups = GROUPS.get(zone);
        if (groups != null) {
            for (Period period : PERIODS.computeIfAbsent(zone, key -> periods(groups))) {
                if (!instant.isBefore(period.start) && instant.isBefore(period.end)) {
                    return period.group;
                }
            }
        }
        return null;
    }

    /** Whether a time zone is the only or the most important one of its region. */
    static boolean isMainZone(String zone) {
        return MAIN_ZONES.contains(zone);
    }

    private static List<Period> periods(String groups) {
        List<Period> periods = new ArrayList<>();
        for (String group : groups.split("\t")) {
            String[] parts = group.split("=");
            periods.add(parts.length == 1
                    ? new Period(group, Instant.EPOCH, Instant.MAX)
                    : new Period(parts[0], LocalDateTime.parse(parts[1]).toInstant(ZoneOffset.UTC),
                            LocalDateTime.parse(parts[2]).toInstant(ZoneOffset.UTC)));
        }
        return periods;
    }

    /**
     * The time zone that people in a region think of when they read the name of a group.
     *
     * @param group
     *            the group
     * @param region
     *            the region
     * @return the time zone
     */
    static String referenceZone(String group, String region) {
        String zone = REFERENCE_ZONES.get(group + ' ' + region);
        return zone == null ? REFERENCE_ZONES.get(group) : zone;
    }

    /** The region of a time zone, or null. */
    static String region(String zone) {
        return REGIONS.get(zone);
    }

    /**
     * The time that a time zone is in a group.
     *
     * @param group
     *            the group
     * @param start
     *            the first time
     * @param end
     *            the time after the last one
     */
    private record Period(String group, Instant start, Instant end) {
    }
}
