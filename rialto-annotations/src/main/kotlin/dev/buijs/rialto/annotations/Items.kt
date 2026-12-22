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
 * Limits the elements of a collection property (D3.8).
 *
 * @property minItems the lowest number of elements, or `-1` for no limit
 * @property maxItems the highest number of elements, or `-1` for no limit
 * @property uniqueItems whether a list with two equal elements is rejected
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.SOURCE)
public annotation class Items(
    val minItems: Int = -1,
    val maxItems: Int = -1,
    val uniqueItems: Boolean = false,
)
