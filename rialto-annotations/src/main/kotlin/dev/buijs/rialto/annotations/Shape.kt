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

import kotlin.reflect.KClass

/**
 * Exports the class as a shape of [source] (D4).
 *
 * Its properties are the constructor parameters, or the components of a record, each with an optional [Role] and
 * narrower constraints of its own (D3.5). A [partial] shape keeps absent, present-null and present-value apart (D4.5).
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
public annotation class Shape(
    val source: KClass<*>,
    val partial: Boolean = false,
)
