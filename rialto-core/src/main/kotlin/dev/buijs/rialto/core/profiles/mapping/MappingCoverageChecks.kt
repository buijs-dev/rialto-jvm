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
 * Checks the coverage of one mapping entry in each of its directions (M2.8, `RIALTO-P025`).
 *
 * Each required property of the output must be covered, and no two entries may fill the same path, or one a path
 * inside the other's (C5.2). Whether the names the entry uses exist is judged by [MappingNameChecks].
 */
internal class MappingCoverageChecks(
    private val context: CheckContext,
    entry: MappingEntry,
) {
    private val mapping = entry.mapping
    private val source = entry.source
    private val target = entry.target
    private val at = entry.at

    /** The discriminator of each union that one of the sides is a variant of. */
    private val discriminators: Set<String> =
        context.contract.discriminatorsOf(source) + context.contract.discriminatorsOf(target)

    /**
     * One direction of the mapping, from [input] to [output].
     *
     * [label] names it in a finding, [produces] tells whether some entry produces a property of the output, and
     * [fills] returns the paths of the output that one entry fills.
     */
    private class Direction(
        val input: MappingSide,
        val output: MappingSide,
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
     * It is covered by an entry under `properties` that produces it, or by a property of the input with the same name
     * that is not ignored. In a mapping of a union variant, the variant's constant covers the discriminator. An output
     * whose required properties are unknown (null) is not checked.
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
                covered || name in discriminators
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
     * Checks that no two entries compete for a path of the output of [direction] (C5.2).
     *
     * Toward the target each entry fills its key; toward the source its `source` paths, or its key without one. Two
     * entries that fill the same path, or one a path inside the other's, make the mapping ambiguous. Presence flags
     * fill nothing here.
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

    /** Returns whether two paths are the same, or one is inside the other. */
    private fun overlaps(
        one: String,
        other: String,
    ): Boolean {
        val (short, long) = listOf(one, other).sortedBy { it.length }
        return long == short || long.startsWith("$short.")
    }

    /** Returns whether an entry produces [name] toward the target: its key or a path under it, presence flags too. */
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
