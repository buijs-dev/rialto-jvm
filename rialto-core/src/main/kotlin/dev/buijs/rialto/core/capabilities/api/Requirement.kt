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

package dev.buijs.rialto.core.capabilities.api

/**
 * The side of an application that a capability belongs to.
 *
 * [CLIENT] is a client of the API of the [SERVER], and [VIEW] stands for the views.
 */
public enum class RequirementSide {
    SERVER,
    CLIENT,
    VIEW,
}

/**
 * A capability or strategy that a contract uses (C8.3).
 *
 * @property profile the profile it belongs to, such as `domain`
 * @property identifier the name of a capability, such as `domain.entity`, or of a strategy, such as `merge-patch`
 * @property pointer the first place in the contract that uses it
 * @property strategy true for a strategy, false for a capability
 * @property side the side it belongs to, or null when every side needs it, as for most strategies
 * @property concern what a strategy is chosen for, such as `pagination`, `identify` or `update`, or null for a
 *   capability
 */
public data class Requirement(
    val profile: String,
    val identifier: String,
    val pointer: String,
    val strategy: Boolean = false,
    val side: RequirementSide? = null,
    val concern: String? = null,
) {
    /**
     * The name of this requirement on the `# capabilities:` line of a test contract.
     *
     * A strategy is written as `<concern>: <strategy>`, as in the levels table of the specification. A capability is
     * written as its identifier, followed by its side when it has one. For example: `rest.client [client]`.
     */
    internal val notation: String
        get() =
            when {
                strategy -> "$concern: $identifier"
                side != null -> "$identifier [${side.name.lowercase()}]"
                else -> identifier
            }
}
