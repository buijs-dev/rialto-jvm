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

package dev.buijs.rialto.core.api.capabilities

/** The side of an application a capability belongs to: the server, a client of its API, or the views. */
public enum class RequirementSide {
    SERVER,
    CLIENT,
    VIEW,
}

/**
 * A capability or strategy that a contract uses (C8.3).
 *
 * @property profile the profile it belongs to, such as `domain`
 * @property identifier the capability, such as `domain.entity`, or for a strategy its name, such as `merge-patch`
 * @property pointer the first place in the contract that uses it
 * @property strategy true for a strategy chosen for a [concern], false for a capability
 * @property side the side it belongs to; null when every side needs it, as for most strategies
 * @property concern for a strategy, the concern it is chosen for: `pagination`, `identify`, `update`, and so on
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
     * How the `# capabilities:` line of a test contract names this requirement.
     *
     * A strategy is written `<concern>: <strategy>`, as in the levels table of the specification. A capability is
     * written as its identifier, followed by its side when it has one (`rest.client [client]`).
     */
    internal val notation: String
        get() =
            when {
                strategy -> "$concern: $identifier"
                side != null -> "$identifier [${side.name.lowercase()}]"
                else -> identifier
            }
}
