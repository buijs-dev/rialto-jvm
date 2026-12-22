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

import dev.buijs.rialto.core.api.diagnostics.Code
import dev.buijs.rialto.core.api.model.MappingProperty
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks the coverage of one mapping entry in each direction it declares (M2.8, `RIALTO-P025`).
 *
 * Each required property of the output must be covered. No two entries may fill the same path, or a path inside the
 * path of the other (C5.2). [MappingNameChecks] checks whether the names in the entry exist.
 */
internal class MappingCoverageChecks(
    private val context: CheckContext,
    entry: MappingEntry,
) {
    private val mapping = entry.mapping
    private val source = entry.source
    private val target = entry.target
    private val at = entry.at

    private val sourceConstants = entry.sourceConstants
    private val targetConstants = entry.targetConstants

    /**
     * One direction of the mapping, from [input] to [output].
     *
     * @property constants the properties of the output that hold the constant of a variant
     * @property label the name of the direction in a finding
     * @property produces returns whether an entry produces the given property of the output
     * @property fills returns the paths of the output that one entry fills
     */
    private class Direction(
        val input: MappingSide,
        val output: MappingSide,
        val constants: Set<String>,
        val label: String,
        val produces: (String) -> Boolean,
        val fills: (String, MappingProperty) -> List<String>,
    )

    fun run() {
        if (mapping.direction != ContractValues.TO_SOURCE) {
            check(
                Direction(
                    input = source,
                    output = target,
                    constants = targetConstants,
                    label = ContractValues.TO_TARGET,
                    produces = ::producedInTarget,
                    fills = { key, _ -> listOf(key) },
                ),
            )
        }

        if (mapping.direction != ContractValues.TO_TARGET) {
            check(
                Direction(
                    input = target,
                    output = source,
                    constants = sourceConstants,
                    label = ContractValues.TO_SOURCE,
                    produces = ::producedInSource,
                    fills = { key, entry -> entry.source?.paths ?: listOf(key) },
                ),
            )
        }
    }

    private fun check(direction: Direction) {
        coverage(direction)
        competing(direction)
    }

    private fun error(
        message: String,
        pointer: Pointer,
        hint: String,
        requirement: String = "M2.8",
    ) = context.error(Code.MAPPING_COVERAGE, message, pointer.text, hint, requirement)

    /**
     * Checks that each required property of the output of [direction] is covered.
     *
     * A property is covered in one of these ways:
     * - An entry under `properties` produces it.
     * - The input has a property with the same name, which is not ignored.
     * - It is a discriminator, whose value follows from the variant or from `variants`.
     *
     * An output whose required properties are unknown (null) is not checked.
     */
    private fun coverage(direction: Direction) {
        val output = direction.output
        val input = direction.input
        val required = output.required ?: return
        val ignored = mapping.ignore.toSet()
        required
            .filterNot { name ->
                val passedOn = name in input.names && name !in ignored
                val covered = direction.produces(name) || passedOn
                covered || name in direction.constants
            }.forEach { name ->
                error(
                    message =
                        "Required property '$name' of ${output.reference} has no coverage ${direction.label} from " +
                            input.reference,
                    pointer = at,
                    hint =
                        "Map it under properties (source, converter, custom: true), or give ${input.reference} a " +
                            "property '$name' that is not ignored",
                )
            }
    }

    /**
     * Checks that no two entries fill the same part of the output of [direction] (C5.2).
     *
     * The mapping is ambiguous when two entries fill the same path, or when one path lies inside the other. For
     * example: `loadout` and `loadout.attributes`.
     *
     * Toward the target, an entry fills its key. Toward the source, it fills its `source` paths, or its key when it has
     * no `source`. Presence flags are left out.
     */
    private fun competing(direction: Direction) {
        val side = "${direction.output.reference} ${direction.label}"
        val filled = mutableMapOf<String, String>()
        mapping.properties
            .filterValues { it.presence == null }
            .forEach { (key, entry) ->
                direction.fills(key, entry).distinct().forEach { path ->
                    val other = filled.entries.firstOrNull { (seen, _) -> overlaps(seen, path) }
                    if (other == null) {
                        filled[path] = key
                    } else {
                        error(
                            message =
                                "'$key' and '${other.value}' both fill " +
                                    "'${listOf(path, other.key).maxBy { it.length }}' of $side",
                            pointer = at / ContractKeys.PROPERTIES / key,
                            hint = "Fill it from one entry; one for the other direction goes in a mapping of its own",
                            requirement = "C5.2",
                        )
                    }
                }
            }
    }

    /** Returns whether two paths are the same, or one lies inside the other. */
    private fun overlaps(
        one: String,
        other: String,
    ): Boolean {
        val (short, long) = listOf(one, other).sortedBy { it.length }
        return long == short || long.startsWith("$short.")
    }

    /**
     * Returns whether an entry produces [name] toward the target.
     *
     * An entry does so when its key is [name] or a path under it. A presence flag counts too.
     */
    private fun producedInTarget(name: String): Boolean =
        mapping.properties.keys.any { it == name || it.startsWith("$name.") }

    /**
     * Returns whether an entry produces [name] toward the source.
     *
     * An entry produces the first property of each of its `source` paths, or its key when it has no `source`. A
     * presence flag produces nothing toward the source.
     */
    private fun producedInSource(name: String): Boolean =
        mapping.properties.any { (key, entry) ->
            val paths = entry.source?.paths ?: listOf(key)
            entry.presence == null && paths.any { it.substringBefore('.') == name }
        }
}
