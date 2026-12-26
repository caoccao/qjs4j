/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.builtins.temporal.duration;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.temporal.TemporalConstants;
import com.caoccao.qjs4j.core.temporal.TemporalDuration;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalUnit;
import com.caoccao.qjs4j.core.temporal.duration.TemporalDurationDouble;
import com.caoccao.qjs4j.core.temporal.rounding.TemporalRoundComputationResult;
import com.caoccao.qjs4j.core.temporal.rounding.TemporalRoundOptions;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;

/** Arithmetic with durations whose units all have a fixed length. */
final class TemporalDurationArithmetic {
    private static final BigInteger MAX_FLOAT64_MICROSECONDS_COMPONENT = new BigInteger("9007199254740991475711");
    private static final BigInteger MAX_FLOAT64_MILLISECONDS_COMPONENT = new BigInteger("9007199254740991487");
    private static final BigInteger MAX_FLOAT64_NANOSECONDS_COMPONENT = new BigInteger("9007199254740991463129087");
    private static final BigInteger MICROSECOND_NANOSECONDS = TemporalConstants.BI_MICROSECOND_NANOSECONDS;
    private static final BigInteger MILLISECOND_NANOSECONDS = TemporalConstants.BI_MILLISECOND_NANOSECONDS;

    private TemporalDurationArithmetic() {
    }

    /**
     * Write a time in units up to the largest one, which can have more nanoseconds than a long can hold.
     *
     * @param context
     *            the context
     * @param nanoseconds
     *            the time
     * @param largestUnit
     *            the largest unit
     * @return the duration, or null after an error
     */
    static TemporalRoundComputationResult balanceTime(JSContext context, BigInteger nanoseconds,
            TemporalUnit largestUnit) {
        TemporalDurationDouble durationFieldOverrides = null;
        TemporalUnit balancingLargestUnit = largestUnit;
        if (largestUnit == TemporalUnit.MILLISECOND) {
            BigInteger millisecondValue = nanoseconds.divide(MILLISECOND_NANOSECONDS);
            if (millisecondValue.abs().compareTo(MAX_FLOAT64_MILLISECONDS_COMPONENT) > 0) {
                return TemporalError.DURATION_FIELD_OUT_OF_RANGE.reject(context);
            }
            BigInteger microsecondRemainder = nanoseconds.remainder(MILLISECOND_NANOSECONDS)
                    .divide(MICROSECOND_NANOSECONDS);
            BigInteger nanosecondRemainder = nanoseconds.remainder(MICROSECOND_NANOSECONDS);
            durationFieldOverrides = new TemporalDurationDouble(0D, 0D, 0D, 0D, 0D, 0D, 0D,
                    millisecondValue.doubleValue(), microsecondRemainder.doubleValue(),
                    nanosecondRemainder.doubleValue());
            if (millisecondValue.abs().bitLength() > 63) {
                balancingLargestUnit = TemporalUnit.SECOND;
            }
        } else if (largestUnit == TemporalUnit.MICROSECOND) {
            BigInteger microsecondValue = nanoseconds.divide(MICROSECOND_NANOSECONDS);
            if (microsecondValue.abs().compareTo(MAX_FLOAT64_MICROSECONDS_COMPONENT) > 0) {
                return TemporalError.DURATION_FIELD_OUT_OF_RANGE.reject(context);
            }
            BigInteger nanosecondRemainder = nanoseconds.remainder(MICROSECOND_NANOSECONDS);
            durationFieldOverrides = new TemporalDurationDouble(0D, 0D, 0D, 0D, 0D, 0D, 0D, 0D,
                    microsecondValue.doubleValue(), nanosecondRemainder.doubleValue());
            if (microsecondValue.abs().bitLength() > 63) {
                balancingLargestUnit = TemporalUnit.SECOND;
            }
        } else if (largestUnit == TemporalUnit.NANOSECOND) {
            if (nanoseconds.abs().compareTo(MAX_FLOAT64_NANOSECONDS_COMPONENT) > 0) {
                return TemporalError.DURATION_FIELD_OUT_OF_RANGE.reject(context);
            }
            durationFieldOverrides = new TemporalDurationDouble(0D, 0D, 0D, 0D, 0D, 0D, 0D, 0D, 0D,
                    nanoseconds.doubleValue());
            if (nanoseconds.abs().bitLength() > 63) {
                balancingLargestUnit = TemporalUnit.SECOND;
            }
        }

        TemporalDuration balancedTimeDuration = TemporalDuration.createBalance(nanoseconds, balancingLargestUnit);
        return new TemporalRoundComputationResult(balancedTimeDuration, durationFieldOverrides);
    }

    static double divide(BigInteger numerator, BigInteger divisor) {
        if (numerator.signum() == 0) {
            return 0D;
        }
        BigInteger normalizedNumerator = numerator;
        BigInteger normalizedDivisor = divisor;
        if (normalizedDivisor.signum() < 0) {
            normalizedNumerator = normalizedNumerator.negate();
            normalizedDivisor = normalizedDivisor.negate();
        }
        if (normalizedDivisor.equals(BigInteger.ONE)) {
            return normalizedNumerator.doubleValue();
        }
        BigDecimal quotient = new BigDecimal(normalizedNumerator).divide(new BigDecimal(normalizedDivisor),
                MathContext.DECIMAL128);
        return quotient.doubleValue();
    }

    static TemporalRoundComputationResult roundWithoutRelativeTo(JSContext context, TemporalDuration durationRecord,
            TemporalRoundOptions roundOptions) {
        BigInteger totalNanoseconds = durationRecord.dayTimeNanoseconds();
        BigInteger roundingUnitNanoseconds = roundOptions.smallestUnit().fixedNanoseconds();
        BigInteger incrementNanoseconds = roundingUnitNanoseconds
                .multiply(BigInteger.valueOf(roundOptions.roundingIncrement()));
        BigInteger roundedNanoseconds = roundOptions.roundingMode().roundBigIntegerToIncrementSigned(totalNanoseconds,
                incrementNanoseconds);
        return balanceTime(context, roundedNanoseconds, roundOptions.largestUnit());
    }

    static double totalWithoutRelativeTo(TemporalDuration durationRecord, TemporalUnit unit) {
        BigInteger totalNanoseconds = durationRecord.dayTimeNanoseconds();
        BigInteger divisorNanoseconds = unit.fixedNanoseconds();
        return divide(totalNanoseconds, divisorNanoseconds);
    }
}
