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

package dev.buijs.rialto.core.capabilities

/** The side of an application a capability belongs to: the server, a client of its API, or the views. */
enum class Side {
    SERVER,
    CLIENT,
    VIEW,
}

/**
 * A capability or strategy a contract uses (C8.3), with the profile it belongs to and where it is used.
 *
 * @property profile the profile, such as `domain`
 * @property identifier the capability, such as `domain.entity`, or for a strategy its name, such as `merge-patch`
 * @property pointer the first place in the contract that uses it
 * @property strategy whether it is a strategy chosen for a [concern], not a capability
 * @property side the side the capability belongs to; null for one every side needs, such as a strategy
 * @property concern for a strategy, the concern it is chosen for: `pagination`, `identify`, `update`, and so on
 */
data class Requirement(
    val profile: String,
    val identifier: String,
    val pointer: String,
    val strategy: Boolean = false,
    val side: Side? = null,
    val concern: String? = null,
) {
    /**
     * How a test contract's `# capabilities:` line names it: `<concern>: <strategy>` for a strategy, as the levels
     * table of the specification does; the identifier of a capability, followed by its side when it has one
     * (`rest.client [client]`).
     */
    val notation: String
        get() =
            when {
                strategy -> "$concern: $identifier"
                side != null -> "$identifier [${side.name.lowercase()}]"
                else -> identifier
            }
}
