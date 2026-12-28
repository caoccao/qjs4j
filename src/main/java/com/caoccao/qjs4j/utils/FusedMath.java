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

/** Fused multiply-add, including a correctly rounded fallback for Android versions before API 30. */
final class FusedMath {
    private static final boolean ANDROID = isAndroidRuntime();

    private FusedMath() {
    }

    static double fma(double left, double right, double addend) {
        if (!ANDROID) {
            return JavaMath.fma(left, right, addend);
        }
        double product = left * right;
        if (!Double.isFinite(left) || !Double.isFinite(right) || !Double.isFinite(addend)) {
            return product + addend;
        }
        BigDecimal result = new BigDecimal(left).multiply(new BigDecimal(right)).add(new BigDecimal(addend));
        if (result.signum() == 0 && product == 0 && addend == 0 && Double.doubleToRawLongBits(product) < 0
                && Double.doubleToRawLongBits(addend) < 0) {
            return -0.0;
        }
        return result.doubleValue();
    }

    private static boolean isAndroidRuntime() {
        String vmName = System.getProperty("java.vm.name", "");
        return vmName.contains("Dalvik") || vmName.contains("ART");
    }

    /** Keep the unavailable method reference out of the class loaded by Android 10. */
    private static final class JavaMath {
        private static double fma(double left, double right, double addend) {
            return Math.fma(left, right, addend);
        }
    }
}
