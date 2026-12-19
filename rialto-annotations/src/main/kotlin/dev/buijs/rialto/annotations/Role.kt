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

/** The `role` of a shape property: who supplies its value (D4). */
public enum class RoleKind { CALLER, APPLICATION, STORAGE, DERIVED }

/**
 * Sets the `role` of a shape property, who supplies its value; without it the caller does.
 *
 * Only the role `APPLICATION` names a [provider], the authored value provider (D4.6), and it must name one.
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.SOURCE)
public annotation class Role(
    val value: RoleKind,
    val provider: String = "",
)
