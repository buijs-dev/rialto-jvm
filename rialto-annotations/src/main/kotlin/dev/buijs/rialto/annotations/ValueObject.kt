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
 * Exports the class as a contract `value` (D2.4).
 *
 * The class is one of these:
 *
 * - a `data class` or a Java record
 * - an `object`, which carries no data
 * - a wrapper of one property with a scalar type
 *
 * A Kotlin `value class` with one scalar property is always a wrapper. Any other class needs [wraps] to be a wrapper.
 * For example: `@ValueObject(wraps = true) record Email(String value)` becomes `wraps: string`.
 *
 * @property invariant the name of the authored validation or construction that guards the value, such as `checkAddress`
 *   (D3.2, D4.3)
 * @property wraps whether the class is a wrapper of its only property, which must have a scalar type
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
public annotation class ValueObject(
    val invariant: String = "",
    val wraps: Boolean = false,
)
