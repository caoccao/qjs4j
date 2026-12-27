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

package com.caoccao.qjs4j.builtins.temporal.duration;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.temporal.TemporalConstants;
import com.caoccao.qjs4j.core.temporal.TemporalDuration;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalUnit;
import com.caoccao.qjs4j.core.temporal.rounding.TemporalRoundOptions;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;

/** Arithmetic with durations whose units all have a fixed length. */
final class TemporalDurationArithmetic {
    private TemporalDurationArithmetic() {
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

    static TemporalDuration roundWithoutRelativeTo(JSContext context, TemporalDuration durationRecord,
            TemporalRoundOptions roundOptions) {
        BigInteger totalNanoseconds = durationRecord.dayTimeNanoseconds();
        BigInteger roundingUnitNanoseconds = roundOptions.smallestUnit().fixedNanoseconds();
        BigInteger incrementNanoseconds = roundingUnitNanoseconds
                .multiply(BigInteger.valueOf(roundOptions.roundingIncrement()));
        BigInteger roundedNanoseconds = roundOptions.roundingMode().roundBigIntegerToIncrementSigned(totalNanoseconds,
                incrementNanoseconds);
        if (roundedNanoseconds.abs().compareTo(TemporalConstants.MAX_ABSOLUTE_TIME_NANOSECONDS) > 0) {
            return (roundOptions.smallestUnit() == TemporalUnit.DAY
                    ? TemporalError.INVALID_DATE_DURATION
                    : TemporalError.TIME_DURATION_OUT_OF_RANGE).reject(context);
        }
        return TemporalDuration.createBalance(roundedNanoseconds, roundOptions.largestUnit());
    }

    static double totalWithoutRelativeTo(TemporalDuration durationRecord, TemporalUnit unit) {
        BigInteger totalNanoseconds = durationRecord.dayTimeNanoseconds();
        BigInteger divisorNanoseconds = unit.fixedNanoseconds();
        return divide(totalNanoseconds, divisorNanoseconds);
    }
}
