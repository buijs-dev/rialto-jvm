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

import dev.buijs.rialto.core.model.Contract
import dev.buijs.rialto.core.model.Property
import dev.buijs.rialto.core.model.TypeExpression
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/** Collects the capabilities of one [profile], each once: at the first place that uses it. */
internal class Found(
    private val profile: String,
    private val side: Side?,
) {
    private val found = mutableListOf<Requirement>()

    fun add(
        capability: String,
        pointer: Pointer,
        side: Side? = this.side,
    ) {
        found += Requirement(profile, "$profile.$capability", pointer.text, side = side)
    }

    fun all(): List<Requirement> = found.distinctBy { it.identifier }
}

/** The capabilities of [profile] that [find] adds, on [side] unless it names another; each once. */
internal fun capabilities(
    profile: String,
    side: Side? = null,
    find: Found.() -> Unit,
): List<Requirement> = Found(profile, side).apply(find).all()

/** Whether a type or shape carries a binary (K2.11). */
internal fun Contract.carriesBinary(name: String): Boolean =
    selectedProperties(name).values.any { it.type == TypeExpression.Scalar.BINARY }

/**
 * The properties of the type [name] as [ContractTypes] resolves them, also of a projection; of a shape the ones
 * it selects of its source (D4.2).
 */
internal fun Contract.selectedProperties(name: String): Map<String, Property> {
    val properties = ContractTypes(this).propertiesOf(name).orEmpty()
    val shape = shapes[name] ?: return properties
    return properties.filterKeys { it in shape.properties }
}
