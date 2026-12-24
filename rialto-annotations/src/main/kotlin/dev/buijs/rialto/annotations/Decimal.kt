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

package dev.buijs.rialto.annotations

/**
 * Gives a `BigDecimal` property the contract type `decimal(p,s)` (K2.12).
 *
 * The annotation also works on the property of a wrapper, which then wraps `decimal(p,s)`. A wrapper is a `value class`
 * or a class with `@ValueObject(wraps = true)`.
 *
 * @property precision the total number of digits, from 1 to 38
 * @property scale the number of digits after the decimal point, from 0 to [precision]
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.SOURCE)
public annotation class Decimal(
    val precision: Int,
    val scale: Int,
)
