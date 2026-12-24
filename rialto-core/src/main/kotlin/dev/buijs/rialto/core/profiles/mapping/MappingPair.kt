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

import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.Mapping
import dev.buijs.rialto.core.model.api.MappingConverterNulls
import dev.buijs.rialto.core.model.api.MappingDirection
import dev.buijs.rialto.core.model.api.MappingProperty
import dev.buijs.rialto.core.model.api.MappingSourcePath
import dev.buijs.rialto.core.validation.Pointer

/** One end of a pair, which is the property at [path] of [side]. */
internal class MappingEnd(
    val side: MappingSide,
    val path: String,
)

/**
 * One direction of a pair, in which the values go from [input] to [output].
 *
 * @property direction toward the target or toward the source, and never both
 */
internal class MappingValueFlow(
    val direction: MappingDirection,
    val input: MappingEnd,
    val output: MappingEnd,
    /** The name of the function that converts the values in this direction, or null when there is none. */
    val converter: String?,
    private val nulls: MappingConverterNulls?,
) {
    /** Whether the converter also receives null (`nulls: pass`) and so decides what null becomes (M3.9). */
    val converterHandlesNull: Boolean
        get() = converter != null && nulls == MappingConverterNulls.PASS
}

/**
 * Two properties whose values correspond in a mapping entry (M3.12).
 *
 * @property property what the entry declares for the pair, which is nothing when it is mapped by its name alone
 * @property source the end on the source side, whatever the direction
 * @property target the end on the target side, whatever the direction
 * @property flows the directions that the entry declares, with the one toward the target first
 * @property pointer the place in the contract that declares the pair
 */
internal class MappingPair(
    val property: MappingProperty,
    val source: MappingEnd,
    val target: MappingEnd,
    val flows: List<MappingValueFlow>,
    val pointer: Pointer,
) {
    val name: String get() = target.path
    val sourceName: String get() = source.path

    /** The directions in which no converter does the work. */
    val unconverted: List<MappingValueFlow> get() = flows.filter { it.converter == null }

    companion object {
        /**
         * Returns the pairs of the mapping [entry].
         *
         * Each key forms a pair with its `source` path, or with the property of the same name when it has no `source`.
         * Each target property without a key forms a pair with the source property of the same name.
         *
         * The following are not pairs:
         * - a property that path keys lead into, because those keys fill it (M2.10)
         * - a path whose first name is missing on its side
         * - a property without a key that the entry ignores
         * - the discriminator of a variant, because its value is a constant
         * - an entry with `custom: true`, `presence`, `version: stored` or a `source` per form
         */
        fun of(entry: MappingEntry): List<MappingPair> {
            val (mapping, source, target) = Triple(entry.mapping, entry.source, entry.target)
            val at = entry.at
            val sourceConstants = entry.sourceConstants
            val targetConstants = entry.targetConstants
            val built = mapping.properties.keys.map { it.substringBefore('.') }
            val keys = mapping.properties.keys + target.names.filter { it !in built }
            return keys.mapNotNull { name ->
                val property = mapping.properties[name] ?: MappingProperty()
                val sourceName = property.sourcePath ?: name
                val named = sourceName.substringBefore('.') in source.names && name.substringBefore('.') in target.names
                val ignored = mapping.leavesOut(name)
                val constant = sourceName in sourceConstants || name in targetConstants
                val pointer = if (name in mapping.properties) at / ContractKeys.PROPERTIES / name else at
                val paired =
                    when {
                        !named -> false
                        ignored || constant -> false
                        else -> !property.decided
                    }

                val sourceEnd = MappingEnd(source, sourceName)
                val targetEnd = MappingEnd(target, name)
                val flows = flows(mapping, property, sourceEnd, targetEnd)
                MappingPair(property, sourceEnd, targetEnd, flows, pointer).takeIf { paired }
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
                    direction = MappingDirection.TO_TARGET,
                    input = source,
                    output = target,
                    converter = converter?.toTarget,
                    nulls = converter?.nulls,
                )

            val toSource =
                MappingValueFlow(
                    direction = MappingDirection.TO_SOURCE,
                    input = target,
                    output = source,
                    converter = converter?.toSource,
                    nulls = converter?.nulls,
                )

            return when (mapping.direction) {
                MappingDirection.TO_TARGET -> listOf(toTarget)
                MappingDirection.TO_SOURCE -> listOf(toSource)
                MappingDirection.BOTH -> listOf(toTarget, toSource)
            }
        }

        /** Whether the value comes from custom code, a presence flag, a stored version or a `source` per form. */
        private val MappingProperty.decided: Boolean
            get() = listOf(custom, presence != null, storedVersion, source is MappingSourcePath.Forms).any { it }
    }
}

/**
 * Returns whether the target property [name] is not mapped because the entry ignores it.
 *
 * This only goes for a property that is mapped by its name alone. A key maps the property, and `ignore` then leaves out
 * the property of that name on the other side.
 */
internal fun Mapping.leavesOut(name: String): Boolean = name !in properties && name in ignore
