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

import dev.buijs.rialto.core.model.api.TypeExpression
import dev.buijs.rialto.core.utilities.orBug
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

/**
 * The values of a number type that has a fixed distance between them, such as `int32` or `decimal(3,1)` (D3.1).
 *
 * The functions never write out the digits of a large exponent, so a bound of `1e-999999999` takes no more time than
 * any other.
 *
 * @property type the type as a contract writes it
 * @property smallest the smallest value of the type
 * @property largest the largest value of the type
 * @property step the distance between two values
 */
internal class DomainNumberRange private constructor(
    val type: String,
    private val smallest: BigDecimal,
    private val largest: BigDecimal,
    private val step: BigDecimal,
) {
    /**
     * Returns the first value from [bound] on, or null when the type has none.
     *
     * @param exclusive whether [bound] itself does not count
     */
    fun first(
        bound: BigDecimal,
        exclusive: Boolean,
    ): BigDecimal? {
        if (bound < smallest) {
            return smallest
        }

        if (bound > largest) {
            return null
        }

        val below = atOrBelow(bound)
        val counts = !exclusive && below.compareTo(bound) == 0
        return (if (counts) below else below + step).takeIf { it <= largest }
    }

    /**
     * Returns the last value up to [bound], or null when the type has none.
     *
     * @param exclusive whether [bound] itself does not count
     */
    fun last(
        bound: BigDecimal,
        exclusive: Boolean,
    ): BigDecimal? {
        if (bound > largest) {
            return largest
        }

        if (bound < smallest) {
            return null
        }

        val below = atOrBelow(bound)
        val excluded = exclusive && below.compareTo(bound) == 0
        return (if (excluded) below - step else below).takeIf { it >= smallest }
    }

    /** Returns the last value that is not above [bound], which lies in the range. */
    private fun atOrBelow(bound: BigDecimal): BigDecimal {
        val beyond = bound.scale() - step.scale()
        // Closer to zero than one step: its digits all come after those of the type.
        if (beyond >= bound.precision()) {
            return if (bound.signum() < 0) -step else BigDecimal.ZERO
        }

        return bound.setScale(step.scale(), RoundingMode.FLOOR)
    }

    companion object {
        /** Returns the range of [scalar], or null when it is no number or has values as close together as one likes. */
        fun of(scalar: TypeExpression.Scalar): DomainNumberRange? =
            when (scalar.name) {
                TypeExpression.Scalar.INT32 -> {
                    whole(scalar.name, Int.MIN_VALUE.toBigDecimal(), Int.MAX_VALUE.toBigDecimal())
                }
                TypeExpression.Scalar.INT64 -> {
                    whole(scalar.name, Long.MIN_VALUE.toBigDecimal(), Long.MAX_VALUE.toBigDecimal())
                }
                else -> {
                    // Only a decimal(p,s) has a precision, and then also a scale.
                    scalar.precision?.let { decimal(it, scalar.scale.orBug("A decimal with a precision has a scale")) }
                }
            }

        private fun whole(
            type: String,
            smallest: BigDecimal,
            largest: BigDecimal,
        ) = DomainNumberRange(type, smallest, largest, step = BigDecimal.ONE)

        private fun decimal(
            precision: Int,
            scale: Int,
        ): DomainNumberRange {
            val largest = BigDecimal(BigInteger.TEN.pow(precision) - BigInteger.ONE, scale)
            return DomainNumberRange(
                type = "decimal($precision,$scale)",
                smallest = -largest,
                largest = largest,
                step = BigDecimal(BigInteger.ONE, scale),
            )
        }
    }
}
