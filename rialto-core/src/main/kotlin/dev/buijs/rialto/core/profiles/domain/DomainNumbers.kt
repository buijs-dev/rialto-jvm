/**
 * Copyright (c) 2021 - 2026 Buijs Software
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on
 * an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */

package dev.buijs.rialto.core.profiles.domain

import java.math.BigDecimal
import java.math.BigInteger

/**
 * Checks whether this number is a whole multiple of the positive number [of], as `multipleOf` requires.
 *
 * The check is exact. It never writes out the digits of a large exponent, so `1e-99999999` takes no more time than
 * `0.1`.
 */
internal fun BigDecimal.isMultipleOf(of: BigDecimal): Boolean {
    val digits = unscaledValue()
    val divisor = of.unscaledValue()
    val shift = of.scale().toLong() - scale()
    val remainder =
        when {
            shift >= 0 -> (digits * BigInteger.TEN.modPow(BigInteger.valueOf(shift), divisor)).mod(divisor)
            // The divisor has more digits than the number, so only zero is a multiple of it.
            -shift >= precision() -> digits
            else -> digits.mod(divisor * BigInteger.TEN.pow(-shift.toInt()))
        }

    return remainder.signum() == 0
}

/**
 * Returns this number without trailing zeros, so that `100`, `1e2` and `100.0` become equal.
 *
 * A [BigDecimal] can hold an exponent of about two billion. When removing the zeros would exceed that limit, the number
 * is returned unchanged.
 */
internal fun BigDecimal.withoutTrailingZeros(): BigDecimal =
    try {
        stripTrailingZeros()
    } catch (_: ArithmeticException) {
        this
    }
