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
 * Exports the class as a contract `entity` (D2).
 *
 * The property marked [Identity] is the identity of the entity. When several properties are marked, they form a
 * composite identity (D2.2).
 *
 * @property aggregateRoot whether the entity is the root of an aggregate (D3.3)
 * @property invariant the name of the authored validation or construction that guards the entity, such as
 *   `checkBooking` (D3.2)
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
public annotation class Entity(
    val aggregateRoot: Boolean = false,
    val invariant: String = "",
)
