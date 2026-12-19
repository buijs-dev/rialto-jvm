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

import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.model.Mapping
import dev.buijs.rialto.core.api.model.MappingProperty
import dev.buijs.rialto.core.api.model.MappingSourcePath
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import dev.buijs.rialto.core.validation.Pointer

/** One end of a pair: the property at [path] of [side]. */
internal class MappingEnd(
    val side: MappingSide,
    val path: String,
)

/** The values of a pair in one [direction] (`toTarget` or `toSource`): they go from [input] to [output]. */
internal class MappingValueFlow(
    val direction: String,
    val input: MappingEnd,
    val output: MappingEnd,
    /** The function that converts the values in this direction, or null. */
    val converter: String?,
    private val nulls: String?,
) {
    /** Whether the converter is called with null itself (`nulls: pass`, M3.9), and so decides what null becomes. */
    val converterHandlesNull: Boolean
        get() = converter != null && nulls == ContractValues.PASS
}

/**
 * One pair of a mapping entry (M3.12): the target path [name] and the source path [sourceName] whose values correspond,
 * declared at [pointer]. Its [flows] are the directions the entry declares: toward the target first.
 */
internal class MappingPair(
    val name: String,
    val sourceName: String,
    val flows: List<MappingValueFlow>,
    val pointer: Pointer,
) {
    companion object {
        /**
         * Returns the pairs of the mapping of [entry]: each key, also a path key, with its `source` path, and each property of the
         * target mapped by its name alone. A property that path keys lead into is covered by them (M2.10), not by name. A pair names a property of each side, neither is ignored, and it is no
         * constant of a variant. An entry whose value authored code gives, a presence flag, a stored version and a
         * `source` per form are no pair.
         */
        fun of(
            contract: Contract,
            entry: MappingEntry,
        ): List<MappingPair> {
            val (mapping, source, target) = Triple(entry.mapping, entry.source, entry.target)
            val at = entry.at
            val constants = contract.discriminatorsOf(source) + contract.discriminatorsOf(target)
            val built = mapping.properties.keys.map { it.substringBefore('.') }
            val keys = mapping.properties.keys + target.names.filter { it !in built }
            return keys.mapNotNull { name ->
                val property = mapping.properties[name] ?: MappingProperty()
                val sourceName = property.sourcePath ?: name
                val named = sourceName.substringBefore('.') in source.names && name.substringBefore('.') in target.names
                val ignored = listOf(name, sourceName).any { it in mapping.ignore }
                val constant = sourceName in constants || name in constants
                val pointer = if (name in mapping.properties) at / ContractKeys.PROPERTIES / name else at
                val paired =
                    when {
                        !named -> false
                        ignored || constant -> false
                        else -> !property.decided
                    }

                val flows = flows(mapping, property, MappingEnd(source, sourceName), MappingEnd(target, name))
                MappingPair(name, sourceName, flows, pointer).takeIf { paired }
            }
        }

        /** Returns the flow of each direction [mapping] declares between [source] and [target]. */
        private fun flows(
            mapping: Mapping,
            entry: MappingProperty,
            source: MappingEnd,
            target: MappingEnd,
        ): List<MappingValueFlow> {
            val converter = entry.converter
            val toTarget =
                MappingValueFlow(
                    direction = ContractValues.TO_TARGET,
                    input = source,
                    output = target,
                    converter = converter?.toTarget,
                    nulls = converter?.nulls,
                )

            val toSource =
                MappingValueFlow(
                    direction = ContractValues.TO_SOURCE,
                    input = target,
                    output = source,
                    converter = converter?.toSource,
                    nulls = converter?.nulls,
                )

            return when (mapping.direction) {
                ContractValues.TO_TARGET -> listOf(toTarget)
                ContractValues.TO_SOURCE -> listOf(toSource)
                else -> listOf(toTarget, toSource)
            }
        }

        /** Whether authored code, a presence flag, a stored version or a `source` per form gives the value. */
        private val MappingProperty.decided: Boolean
            get() = custom || presence != null || storedVersion || source is MappingSourcePath.Forms
    }
}
