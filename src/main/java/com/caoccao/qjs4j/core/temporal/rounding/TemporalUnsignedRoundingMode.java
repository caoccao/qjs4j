/*
 * Copyright (c) 2025-2027. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.core.temporal.rounding;

import com.caoccao.qjs4j.core.temporal.TemporalOptionNames;

import java.util.Map;

/**
 * Internal unsigned rounding mode, obtained by applying the sign of a value to a {@link TemporalRoundingMode}.
 * <p>
 * Mirrors Rust temporal_rs {@code UnsignedRoundingMode} (options.rs:791-804).
 */
public enum TemporalUnsignedRoundingMode {
    HALF_EVEN("half-even"),
    HALF_INFINITY("half-infinity"),
    HALF_ZERO("half-zero"),
    INFINITY("infinity"),
    ZERO("zero");

    private static final Map<String, TemporalUnsignedRoundingMode> BY_NAME = TemporalOptionNames.index(values(),
            option -> option.jsName);
    private final String jsName;

    TemporalUnsignedRoundingMode(String jsName) {
        this.jsName = jsName;
    }

    public long getRoundedUnit(long roundingFloor, long roundingCeiling, int comparison, boolean evenCardinality) {
        return switch (this) {
            case ZERO -> roundingFloor;
            case INFINITY -> roundingCeiling;
            case HALF_ZERO -> {
                if (comparison <= 0) {
                    yield roundingFloor;
                } else {
                    yield roundingCeiling;
                }
            }
            case HALF_INFINITY -> {
                if (comparison < 0) {
                    yield roundingFloor;
                } else {
                    yield roundingCeiling;
                }
            }
            case HALF_EVEN -> {
                if (comparison < 0) {
                    yield roundingFloor;
                } else if (comparison > 0) {
                    yield roundingCeiling;
                } else if (evenCardinality) {
                    yield roundingFloor;
                } else {
                    yield roundingCeiling;
                }
            }
        };
    }

    /**
     * Parses a JS unsigned rounding mode string. Returns {@code null} if not recognized.
     */
    public static TemporalUnsignedRoundingMode fromString(String text) {
        return BY_NAME.get(text);
    }
}
