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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.function.IntUnaryOperator;

/**
 * How many digits of a number a format shows, and how it rounds the number to them.
 *
 * @param priority
 *            which of the two kinds of digits decides
 * @param minimumFractionDigits
 *            the least number of decimals
 * @param maximumFractionDigits
 *            the greatest number of decimals
 * @param minimumSignificantDigits
 *            the least number of significant digits
 * @param maximumSignificantDigits
 *            the greatest number of significant digits
 * @param increment
 *            what the last digits are rounded to a multiple of
 * @param mode
 *            the value of {@code roundingMode}
 * @param hidesZeroDecimals
 *            whether an integer has no decimals, even if there is a least number of them
 */
record NumberRounding(Priority priority, int minimumFractionDigits, int maximumFractionDigits,
        int minimumSignificantDigits, int maximumSignificantDigits, int increment, String mode,
        boolean hidesZeroDecimals) {
    /**
     * The rounding that the options of a formatter ask for.
     *
     * @param digits
     *            the settings
     * @return the rounding
     */
    static NumberRounding of(IntlNumberOptions.NumberDigits digits) {
        IntlNumberOptions.RoundingOptions options = digits.rounding();
        boolean significant = digits.usesSignificant();
        return new NumberRounding(Priority.of(significant, options.roundingPriority()), digits.fraction().minimum(),
                digits.fraction().maximum(), significant ? digits.significant().minimum() : 1,
                significant ? digits.significant().maximum() : 1, options.roundingIncrement(), options.roundingMode(),
                "stripIfInteger".equals(options.trailingZeroDisplay()));
    }

    /** The powers of ten for scientific notation, or for engineering notation, which has multiples of three. */
    static IntUnaryOperator exponents(boolean engineering) {
        int interval = engineering ? 3 : 1;
        return magnitude -> Math.floorDiv(magnitude, interval) * interval;
    }

    /**
     * Round a number.
     *
     * @param number
     *            the number without its sign
     * @param negative
     *            whether the number is negative
     * @return the rounded number, whose scale is the number of decimals to show
     */
    BigDecimal round(BigDecimal number, boolean negative) {
        RoundingMode javaMode = javaMode(negative);
        // The powers of ten of the last digits that are allowed and required.
        int fractionLimit = -maximumFractionDigits;
        int significantLimit = magnitude(number) - maximumSignificantDigits + 1;
        BigDecimal rounded = switch (priority) {
            case FRACTION -> {
                if (increment == 1) {
                    yield roundTo(number, fractionLimit, javaMode);
                }
                BigDecimal step = BigDecimal.valueOf(increment, maximumFractionDigits);
                yield manageable(number, fractionLimit).divide(step, 0, javaMode).multiply(step);
            }
            case SIGNIFICANT -> roundTo(number, significantLimit, javaMode);
            case MORE_PRECISION -> roundTo(number, Math.min(fractionLimit, significantLimit), javaMode);
            case LESS_PRECISION -> roundTo(number, Math.max(fractionLimit, significantLimit), javaMode);
        };
        if (fractionLimit == significantLimit && rounded.signum() != 0 && magnitude(rounded) != magnitude(number)) {
            significantLimit++;
        }
        boolean significant = switch (priority) {
            case FRACTION -> false;
            case SIGNIFICANT -> true;
            case MORE_PRECISION -> significantLimit <= fractionLimit;
            case LESS_PRECISION -> significantLimit > fractionLimit;
        };
        rounded = rounded.stripTrailingZeros();
        int decimals = significant ? minimumSignificantDigits - magnitude(rounded) - 1 : minimumFractionDigits;
        if (hidesZeroDecimals && rounded.scale() <= 0) {
            decimals = 0;
        }
        return rounded.setScale(Math.max(0, Math.max(decimals, rounded.scale())), RoundingMode.UNNECESSARY);
    }

    private RoundingMode javaMode(boolean negative) {
        return switch (mode) {
            case "ceil" -> negative ? RoundingMode.DOWN : RoundingMode.UP;
            case "floor" -> negative ? RoundingMode.UP : RoundingMode.DOWN;
            case "expand" -> RoundingMode.UP;
            case "trunc" -> RoundingMode.DOWN;
            case "halfCeil" -> negative ? RoundingMode.HALF_DOWN : RoundingMode.HALF_UP;
            case "halfFloor" -> negative ? RoundingMode.HALF_UP : RoundingMode.HALF_DOWN;
            case "halfTrunc" -> RoundingMode.HALF_DOWN;
            case "halfEven" -> RoundingMode.HALF_EVEN;
            default -> RoundingMode.HALF_UP;
        };
    }

    /**
     * The power of ten of the first digit of a number, 0 for zero.
     *
     * @param number
     *            the number
     * @return the power
     */
    static int magnitude(BigDecimal number) {
        return number.signum() == 0 ? 0 : number.precision() - number.scale() - 1;
    }

    /**
     * A number that rounds to the same. All numbers that are much smaller than the last digit do, but one with millions
     * of decimals takes long to calculate with.
     */
    private static BigDecimal manageable(BigDecimal number, int limit) {
        return number.signum() != 0 && magnitude(number) < limit - 2
                ? BigDecimal.ONE.scaleByPowerOfTen(limit - 2)
                : number;
    }

    private static BigDecimal roundTo(BigDecimal number, int limit, RoundingMode mode) {
        BigDecimal manageable = manageable(number, limit);
        return -limit < manageable.scale() ? manageable.setScale(-limit, mode) : manageable;
    }

    /**
     * Divide a number by a power of ten that depends on its own, and round it. Rounding can add a digit, which can need
     * another power: 999,999 is 1M rather than 1000K.
     *
     * @param number
     *            the number without its sign
     * @param negative
     *            whether the number is negative
     * @param powers
     *            the power to divide by, from the power of ten of the first digit
     * @return the rounded number and the power
     */
    Scaled scale(BigDecimal number, boolean negative, IntUnaryOperator powers) {
        if (number.signum() == 0) {
            return new Scaled(round(number, negative), 0);
        }
        int magnitude = magnitude(number);
        int power = powers.applyAsInt(magnitude);
        BigDecimal scaled = round(number.movePointLeft(power), negative);
        if (scaled.signum() != 0 && magnitude(scaled) != magnitude - power) {
            int next = powers.applyAsInt(magnitude + 1);
            if (next != power) {
                return new Scaled(round(scaled.movePointLeft(next - power), negative), next);
            }
        }
        return new Scaled(scaled, power);
    }

    /** A rounded number and the power of ten that it was divided by. */
    record Scaled(BigDecimal number, int power) {
    }

    /** Which digits decide where a number is rounded. */
    enum Priority {
        /** The number of decimals. */
        FRACTION,
        /** Whichever of the two is less precise. */
        LESS_PRECISION,
        /** Whichever of the two is more precise. */
        MORE_PRECISION,
        /** The number of significant digits. */
        SIGNIFICANT;

        /** The value for the option {@code roundingPriority}, which matters only if significant digits are used. */
        static Priority of(boolean usesSignificant, String roundingPriority) {
            return !usesSignificant ? FRACTION : switch (roundingPriority) {
                case "morePrecision" -> MORE_PRECISION;
                case "lessPrecision" -> LESS_PRECISION;
                default -> SIGNIFICANT;
            };
        }
    }
}
