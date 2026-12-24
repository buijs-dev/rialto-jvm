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

/** Says when a [Default] applies, as its `phase` in the contract (D3.1). */
public enum class Phase { DECODE, BUSINESS, STORAGE }

/**
 * Sets the `default` of a property (D3.1).
 *
 * @property value the default as JSON text, such as `"\"standard\""` or `"3"`
 * @property phase when the default applies
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.SOURCE)
public annotation class Default(
    val value: String,
    val phase: Phase,
)
