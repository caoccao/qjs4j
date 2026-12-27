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

import com.caoccao.qjs4j.core.intl.LocaleInheritance;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The parts of a day that a locale has names for, such as the morning.
 *
 * @param hours
 *            the period of each hour
 * @param noon
 *            whether noon has a name of its own
 */
record DayPeriods(String[] hours, boolean noon) {
    private static final Map<String, DayPeriods> PERIODS = new HashMap<>();

    static {
        for (String line : DateFormatData.DAY_PERIODS) {
            int separator = line.indexOf('\t');
            String[] names = line.substring(0, separator).split(" ");
            boolean noon = false;
            for (int index = 24; index < names.length; index++) {
                noon |= names[index].equals("noon");
            }
            String[] hours = new String[24];
            System.arraycopy(names, 0, hours, 0, hours.length);
            DayPeriods periods = new DayPeriods(hours, noon);
            for (String locale : line.substring(separator + 1).split(" ")) {
                PERIODS.put(locale, periods);
            }
        }
    }

    /**
     * The periods of a locale.
     *
     * @param locale
     *            the locale
     * @return the periods, or null if it has none but the halves of the day
     */
    static DayPeriods of(Locale locale) {
        // The rules do not have the parents that other data has: zh_Hant has those of zh.
        String name = LocaleInheritance.chain(locale).get(0);
        while (!PERIODS.containsKey(name) && name.indexOf('_') > 0) {
            name = name.substring(0, name.lastIndexOf('_'));
        }
        return PERIODS.get(name);
    }
}
