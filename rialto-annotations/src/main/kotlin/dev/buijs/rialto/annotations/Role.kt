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

/** Says who supplies the value of a shape property, as its `role` in the contract (D4). */
public enum class RoleKind { CALLER, APPLICATION, STORAGE, DERIVED }

/**
 * Sets who supplies the value of a shape property.
 *
 * A property without this annotation has the role `CALLER`.
 *
 * @property provider the name of the authored value provider, which is required for the role `APPLICATION` and not
 *   allowed for any other role (D4.6)
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.SOURCE)
public annotation class Role(
    val value: RoleKind,
    val provider: String = "",
)
