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

import dev.buijs.rialto.core.capabilities.api.Requirement
import dev.buijs.rialto.core.capabilities.api.RequirementSide
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.TypeExpression
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/**
 * Collects the capabilities of one [profile].
 *
 * Each capability is kept once, with the pointer and side of the first place that adds it. A capability gets the
 * default [side] unless [add] names another one.
 */
internal class RequirementCollector(
    private val profile: String,
    private val side: RequirementSide?,
) {
    private val found = mutableListOf<Requirement>()

    fun add(
        capability: String,
        pointer: Pointer,
        side: RequirementSide? = this.side,
    ) {
        found += Requirement(profile, "$profile.$capability", pointer.text, side = side)
    }

    fun all(): List<Requirement> = found.distinctBy { it.identifier }
}

/**
 * Returns the capabilities of [profile] that [find] adds, each once.
 *
 * @param side the side of a capability for which [find] names no other
 */
internal fun capabilities(
    profile: String,
    side: RequirementSide? = null,
    find: RequirementCollector.() -> Unit,
): List<Requirement> = RequirementCollector(profile, side).apply(find).all()

/**
 * Checks whether the type or shape [name] has a property of type `binary` (K2.11).
 *
 * Only a property whose type is exactly `binary` counts. A list of binaries does not.
 */
internal fun Contract.carriesBinary(name: String): Boolean =
    selectedProperties(name).values.any { it.type == TypeExpression.Scalar.BINARY }

/**
 * Returns the properties of the type or shape [name], as [ContractTypes] resolves them.
 *
 * For a shape, the result holds only the properties that the shape selects from its source (D4.2). The map is empty
 * when the properties are unknown, for example when [name] does not exist.
 */
internal fun Contract.selectedProperties(name: String): Map<String, Property> {
    val properties = ContractTypes(this).propertiesOf(name).orEmpty()
    val shape = shapes[name] ?: return properties
    return properties.filterKeys { it in shape.properties }
}
