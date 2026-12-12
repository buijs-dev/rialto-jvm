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
 * A contract `enum` (K2.7) on an enum class or on the sealed form; an enum class referenced by an exported type is
 * exported without it. The sealed form is a `sealed interface` with a `data object` per member: the member is its
 * `wire` (`override val wire = "standard"`), or else its name with a lower-case first letter, such as `sameDay` for
 * `SameDay`. An [extensible] enum keeps an unknown member, so it takes the sealed form with
 * `data class Other(override val wire: String)`. A closed enum may take it too, such as for members that are no
 * Kotlin names.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
annotation class Enum(
    val extensible: Boolean = false,
)
