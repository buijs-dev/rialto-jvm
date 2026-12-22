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
 * Sets the numeric bounds of a property.
 *
 * Bounds are written as text, such as `"1"` or `"0.5"`, so that both integers and decimals fit. An empty text means no
 * bound.
 *
 * @property minimum the lowest value allowed
 * @property maximum the highest value allowed
 * @property exclusiveMinimum the bound that the value must be above
 * @property exclusiveMaximum the bound that the value must be below
 * @property multipleOf a number above 0 that the value must be a multiple of, such as `"0.01"`
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.SOURCE)
public annotation class Range(
    val minimum: String = "",
    val maximum: String = "",
    val exclusiveMinimum: String = "",
    val exclusiveMaximum: String = "",
    val multipleOf: String = "",
)
