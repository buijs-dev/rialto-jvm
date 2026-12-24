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
 * Requires a nullable property to be null while an enum property holds one of [members] (`absentWhen`, D3.6).
 *
 * For example: with `@AbsentWhen("winCondition", "elimination", "time")`, the property is null while `winCondition` is
 * `elimination` or `time`.
 *
 * @property property the name of an enum property of the same type
 * @property members the enum values for which the annotated property is null
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.SOURCE)
public annotation class AbsentWhen(
    val property: String,
    vararg val members: String,
)
