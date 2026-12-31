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

import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.MappingDirection
import dev.buijs.rialto.core.model.api.MappingProperty
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks the coverage of one mapping entry in each direction it declares (M2.8, `RIALTO-P025`).
 *
 * Each required property of the output must be covered, as [MappingUncovered] describes. No two entries may fill the same
 * path, or a path inside the path of the other (C5.2). [MappingNameChecks] checks whether the names in the entry exist.
 */
internal class MappingCoverageChecks(
    private val context: CheckContext,
    entry: MappingEntry,
    private val uncovered: MappingUncovered,
) {
    private val mapping = entry.mapping
    private val source = entry.source
    private val target = entry.target
    private val at = entry.at

    /**
     * One direction of the mapping, from [input] to [output].
     *
     * @property label the name of the direction in a finding
     * @property fills returns the paths of the output that one entry fills
     */
    private class Direction(
        val input: MappingSide,
        val output: MappingSide,
        val label: String,
        val fills: (String, MappingProperty) -> List<String>,
    )

    fun run() {
        if (mapping.direction.towardTarget) {
            val direction =
                Direction(
                    input = source,
                    output = target,
                    label = MappingDirection.TO_TARGET.label,
                    fills = { key, _ -> listOf(key) },
                )

            for (name in uncovered.inTarget) {
                reportMissingCoverage(direction, name, "$name: {source: <property>}", "M2.8")
            }

            for (path in uncovered.insideTarget) {
                reportMissingCoverage(direction, path, "$path: {source: <property>}", "M2.10")
            }

            checkCompetingEntries(direction)
        }

        if (mapping.direction.towardSource) {
            val direction =
                Direction(
                    input = target,
                    output = source,
                    label = MappingDirection.TO_SOURCE.label,
                    fills = { key, property -> property.source?.paths ?: listOf(key) },
                )

            for (name in uncovered.inSource) {
                reportMissingCoverage(direction, name, "<property>: {source: $name}", "M2.8")
            }

            checkCompetingEntries(direction)
        }
    }

    private fun reportError(
        message: String,
        pointer: Pointer,
        hint: String,
        requirement: String,
    ) = context.error(Code.MAPPING_COVERAGE, message, pointer.text, hint, requirement)

    /**
     * Reports the required property [name] of the output of [direction], which no entry covers.
     *
     * @param example an entry that covers it
     */
    private fun reportMissingCoverage(
        direction: Direction,
        name: String,
        example: String,
        requirement: String,
    ) = reportError(
        message =
            "Required property '$name' of ${direction.output.reference} has no coverage ${direction.label} from " +
                direction.input.reference,
        pointer = at,
        hint = "Map it under properties, such as $example, or give it a value with custom: true",
        requirement = requirement,
    )

    /**
     * Checks that no two entries fill the same part of the output of [direction] (C5.2).
     *
     * The mapping is ambiguous when two entries fill the same path, or when one path lies inside the other. For
     * example: `loadout` and `loadout.attributes`.
     *
     * Toward the target, an entry fills its key. Toward the source, it fills its `source` paths, or its key when it has
     * no `source`. Presence flags are left out.
     */
    private fun checkCompetingEntries(direction: Direction) {
        val keyByPath = mutableMapOf<String, String>()
        for ((key, path) in filledPaths(direction)) {
            val conflict =
                keyByPath.entries.firstOrNull { (existingPath, _) ->
                    pathsOverlap(direction.output, existingPath, path)
                }

            if (conflict == null) {
                keyByPath[path] = key
            } else {
                val deepestPath = listOf(path, conflict.key).maxBy { it.length }
                reportError(
                    message =
                        "'$key' and '${conflict.value}' both fill '$deepestPath' of ${direction.output.reference} " +
                            direction.label,
                    pointer = at / ContractKeys.PROPERTIES / key,
                    hint = "Fill it from one entry; one for the other direction goes in a mapping of its own",
                    requirement = "C5.2",
                )
            }
        }
    }

    /** Returns each key under `properties` with each path that it fills in the output of [direction]. */
    private fun filledPaths(direction: Direction): List<Pair<String, String>> =
        mapping.properties
            .filterValues { it.presence == null }
            .flatMap { (key, property) -> direction.fills(key, property).distinct().map { path -> key to path } }

    /** Returns whether two paths on [side] are the same, or one lies inside the other. */
    private fun pathsOverlap(
        side: MappingSide,
        first: String,
        second: String,
    ): Boolean {
        val firstSteps = side.stepsOf(first)
        val secondSteps = side.stepsOf(second)
        return firstSteps.isAtOrUnder(secondSteps) || secondSteps.isAtOrUnder(firstSteps)
    }
}
