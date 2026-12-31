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
package dev.buijs.rialto.core.profiles.mapping

import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.TypeExpression
import dev.buijs.rialto.core.validation.ContractTypes

/**
 * The required properties of the output that a mapping entry does not cover, for each direction it declares.
 *
 * An entry covers a property when an entry under `properties` produces it (M2.8). An equal name on the other side covers
 * nothing, and neither does `ignore` (M2.2). A discriminator is covered by the variant or by `variants`.
 *
 * Nothing is uncovered in an output whose required properties are unknown, or in a union mapping: the generators check
 * the coverage of shapes and unions (M2.1).
 */
internal class MappingUncovered(
    private val entry: MappingEntry,
    private val contract: Contract,
) {
    private val mapping = entry.mapping
    private val source = entry.source
    private val types = ContractTypes(contract)

    /** The names of the required target properties without coverage. Empty when no values go toward the target. */
    val inTarget: Set<String> =
        if (mapping.direction.towardTarget) {
            uncovered(entry.target, entry.targetConstants, ::producedInTarget)
        } else {
            emptySet()
        }

    /** The names of the required source properties without coverage. Empty when no values go toward the source. */
    val inSource: Set<String> =
        if (mapping.direction.towardSource) {
            uncovered(entry.source, entry.sourceConstants, ::producedInSource)
        } else {
            emptySet()
        }

    /**
     * The paths `<p>.<q>` of the target without coverage, where path keys build `<p>` and its type requires `<q>`
     * (M2.10).
     *
     * Empty when no values go toward the target. A shape has none, because the generators check its coverage.
     */
    val insideTarget: Set<String> =
        if (mapping.direction.towardTarget && entry.target.required != null) {
            findUncoveredInsideTarget()
        } else {
            emptySet()
        }

    /** Finds required nested paths `<p>.<q>` inside target properties built by path keys without a direct mapping. */
    private fun findUncoveredInsideTarget(): Set<String> {
        val mappedKeys = mapping.properties.keys
        val propertiesBuiltByPaths =
            entry.pathKeys
                .map { path -> path.substringBefore('.') }
                .toSet() - mappedKeys

        return propertiesBuiltByPaths.flatMapTo(mutableSetOf(), ::requiredInside) - mappedKeys
    }

    private fun uncovered(
        output: MappingSide,
        constants: Set<String>,
        produced: (String) -> Boolean,
    ): Set<String> {
        if (entry.betweenUnions) {
            return emptySet()
        }

        return output.required
            .orEmpty()
            .filterNot { it in constants || produced(it) }
            .toSet()
    }

    /**
     * Returns the paths of the required properties inside the target property [name].
     *
     * The result is empty when no path key can lead into [name], which [MappingNameChecks] reports.
     */
    private fun requiredInside(name: String): List<String> {
        val property = (entry.target as MappingSide.Internal).properties[name] ?: return emptyList()
        val properties = types.filledInside(property) ?: return emptyList()
        val constants = contract.discriminatorsOf((property.typeExpression as TypeExpression.Named).name)
        return (MappingSide.requiredOf(properties) - constants).map { "$name.$it" }
    }

    /**
     * Returns whether an entry produces [name] toward the target.
     *
     * An entry does so when its key is [name] or a path under it. A presence flag counts too.
     */
    private fun producedInTarget(name: String): Boolean = entry.targetSteps.any { it.first() == name }

    /**
     * Returns whether an entry produces [name] toward the source.
     *
     * An entry produces the first property of each of its `source` paths, or its key when it has no `source`. A
     * presence flag produces nothing toward the source.
     */
    private fun producedInSource(name: String): Boolean =
        mapping.properties.any { (key, property) ->
            val paths = property.source?.paths ?: listOf(key)
            property.presence == null && paths.any { source.stepsOf(it).first() == name }
        }
}
