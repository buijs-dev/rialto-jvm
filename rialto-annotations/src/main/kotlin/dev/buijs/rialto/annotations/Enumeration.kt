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
 * Exports an enum class, a Java enum or a sealed interface as a contract `enum` (K2.7).
 *
 * **When to use it.** An enum class or Java enum that an exported type refers to is also exported without this
 * annotation. A sealed interface always needs the annotation.
 *
 * **Sealed form.** A sealed interface has one member per value. In Kotlin a member is a `data object` or an `object`,
 * and its value is its property `wire`, such as `override val wire = "standard"`. In Java a member is a record without
 * components, and its value is what its `wire()` returns.
 *
 * **Members without `wire`.** The value is then the name of the member with a lower-case first letter. For example:
 * `SameDay` has the value `sameDay`. When the interface itself gives `wire` a value, every member needs its own.
 *
 * **Closed enums.** A closed enum may use the sealed form too. This helps when its values are not valid names in the
 * language.
 *
 * **Extensible enums.** An [extensible] enum keeps a value that it does not know, which an enum class cannot do. It
 * therefore needs the sealed form, with a member `Other` that holds the unknown value. Write
 * `data class Other(override val wire: String)` in Kotlin and `record Other(String wire)` in Java.
 *
 * **Name.** The annotation is not called `Enum`, because Java, Kotlin and Dart have a core class with that name.
 *
 * @property extensible whether the enum accepts values that it does not know
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
public annotation class Enumeration(
    val extensible: Boolean = false,
)
