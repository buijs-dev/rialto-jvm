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
 * Exports an enum class, a Java enum or a sealed interface as a contract `enum` (`kind: enum`, K2.7).
 *
 * An enum class that an exported type refers to is exported without this annotation. The sealed form is a
 * `sealed interface` with one member per value: in Kotlin a `data object`, whose value is its `wire`
 * (`override val wire = "standard"`), and in Java a record without components, whose value is what its `wire()`
 * returns. Without `wire`, the value is the member's name with a lower-case first letter, such as `sameDay` for
 * `SameDay`. A closed enum may take the sealed form too, such as for values that are no valid names in the language.
 *
 * An [extensible] enum keeps a value it does not know, so it takes the sealed form with a holder `Other`:
 * `data class Other(override val wire: String)` in Kotlin, `record Other(String wire)` in Java.
 *
 * The annotation is not called `Enum`, because Java, Kotlin and Dart have a class of that name in their core.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
public annotation class Enumeration(
    val extensible: Boolean = false,
)
