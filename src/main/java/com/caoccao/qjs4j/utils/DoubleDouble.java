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

package com.caoccao.qjs4j.utils;

import java.math.BigDecimal;

/**
 * A number as the sum of the nearest double and the rest, which has about 106 bits. The operations leave out terms that
 * are smaller than the last of these.
 *
 * @param high
 *            the nearest double
 * @param low
 *            the rest
 */
record DoubleDouble(double high, double low) {
    /** The product with another number of two parts. */
    DoubleDouble multiply(double otherHigh, double otherLow) {
        double product = high * otherHigh;
        return sum(product, FusedMath.fma(high, otherHigh, -product) + (high * otherLow + low * otherHigh));
    }

    /** The sum with a number that is small enough to belong to the rest. */
    DoubleDouble plus(double small) {
        return sum(high, low + small);
    }

    /**
     * The nearest double.
     *
     * @param maxError
     *            the relative error that the value can have
     * @return the double, or NaN when the error could change it
     */
    double round(double maxError) {
        double error = high * maxError;
        double rounded = high + (low + error);
        return rounded == high + (low - error) ? rounded : Double.NaN;
    }

    /** The exact sum of two numbers, whichever is larger. */
    static DoubleDouble exactSum(double left, double right) {
        double sum = left + right;
        double rightPart = sum - left;
        return new DoubleDouble(sum, left - (sum - rightPart) + (right - rightPart));
    }

    static DoubleDouble of(BigDecimal value) {
        double high = value.doubleValue();
        return new DoubleDouble(high, value.subtract(new BigDecimal(high)).doubleValue());
    }

    /** The exact sum of a number and a smaller one. */
    static DoubleDouble sum(double large, double small) {
        double sum = large + small;
        return new DoubleDouble(sum, large - sum + small);
    }
}
