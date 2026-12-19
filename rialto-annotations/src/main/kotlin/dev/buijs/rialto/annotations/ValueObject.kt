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
 * Exports the class as a contract `value` (`kind: value`, D2.4).
 *
 * It goes on a `data class` or Java record, an `object` that carries no data, or a wrapper (`wraps`) of one scalar
 * property. [invariant] names the authored validation or construction that guards it, such as `checkAddress`
 * (D3.2, D4.3).
 *
 * @property wraps whether the value is a wrapper of its one property, which needs a scalar type: a Java record
 *   `@ValueObject(wraps = true) record Email(String value)` is `wraps: string`. A Kotlin `value class` with one scalar
 *   property is always a wrapper.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
public annotation class ValueObject(
    val invariant: String = "",
    val wraps: Boolean = false,
)
