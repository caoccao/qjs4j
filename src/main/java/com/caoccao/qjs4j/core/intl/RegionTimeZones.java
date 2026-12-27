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

package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.core.intl.date.DateZoneNames;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** The time zones of the regions. They are those of {@code Intl.supportedValuesOf}, so all formatters accept them. */
final class RegionTimeZones {
    /** The region of time zones that belong to no country, such as UTC. */
    private static final String WORLD = "001";
    private static final Map<String, List<String>> ZONES = IntlBuiltins.primaryTimeZones().stream()
            .collect(Collectors.groupingBy(RegionTimeZones::region));

    private RegionTimeZones() {
    }

    /**
     * The time zones of a region (TimeZonesOfLocale of ECMA-402).
     *
     * @param region
     *            the code of the region
     * @return the sorted names of the time zones; there are none for a region without one of its own
     */
    static List<String> of(String region) {
        return ZONES.getOrDefault(region, List.of());
    }

    private static String region(String zone) {
        String region = DateZoneNames.region(zone);
        if (region != null) {
            return region;
        }
        // Java can have a city that is newer than the data of CLDR, which has no region then.
        return zone.equals("UTC") || zone.startsWith("Etc/") ? WORLD : "";
    }
}
