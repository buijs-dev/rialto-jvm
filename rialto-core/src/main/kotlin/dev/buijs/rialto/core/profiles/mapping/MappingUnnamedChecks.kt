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
import dev.buijs.rialto.core.model.api.MappingProperty
import dev.buijs.rialto.core.validation.CheckContext

private typealias PropertyPath = List<String>

/**
 * Checks that a mapping entry names each property of both sides, also one that is nullable (M2.11, `RIALTO-P025`).
 *
 * **Names.** These name a property:
 * - A key under `properties` names a property of the target, and a `source` one of the source.
 * - A `custom: true` key names the property on each side that has it.
 * - A `version: stored` key names a property of the external side only.
 * - `ignore` names the property on each side that has it.
 *
 * **Paths.** Where a path goes into a property, the entry names each property inside it too, by a path. That is not
 * needed when the entry also maps the property as a whole.
 *
 * **Exceptions.** [MappingPlaces] leaves out the properties that need no name. In a union mapping no property needs one,
 * because each pair of variants has a mapping of its own (M3.10).
 *
 * A property that [uncovered] holds is skipped, because [MappingCoverageChecks] reports it.
 */
internal class MappingUnnamedChecks(
    private val context: CheckContext,
    private val entry: MappingEntry,
    private val uncovered: MappingUncovered,
) {
    private val mapping = entry.mapping
    private val source = entry.source
    private val target = entry.target
    private val places = MappingPlaces(context.contract)

    fun run() {
        if (entry.betweenUnions) {
            return
        }

        checkSource()
        checkTarget()
    }

    private fun checkSource() {
        val skip = entry.sourceConstants + uncovered.inSource
        val unnamedPaths = findUnnamedPaths(source, namedInSource()) - skip
        for (path in unnamedPaths) {
            reportUnnamed(
                message = "Property '$path' of ${source.reference} is not named by the mapping to ${target.reference}",
                example = "<property>: {source: $path}",
            )
        }
    }

    private fun checkTarget() {
        val skip =
            buildSet {
                addAll(entry.targetConstants)
                addAll(uncovered.inTarget)
                addAll(uncovered.insideTarget)
            }

        val unnamedPaths = findUnnamedPaths(target, namedInTarget()) - skip
        for (path in unnamedPaths) {
            reportUnnamed(
                message =
                    "Property '$path' of ${target.reference} " +
                        "is not named by the mapping from ${source.reference}",
                example = "$path: {source: <property>}",
            )
        }
    }

    private fun reportUnnamed(
        message: String,
        example: String,
    ) = context.error(
        code = Code.MAPPING_COVERAGE,
        message = message,
        pointer = entry.at.text,
        hint = "Map it under properties, such as $example, or list it under ignore",
        requirement = "M2.11",
    )

    /** Returns the paths on the source side that are named by entries under `properties`. */
    private fun namedInSource(): Set<PropertyPath> {
        val rawPaths =
            buildList {
                for ((key, property) in mapping.properties) {
                    addAll(property.source?.paths.orEmpty())
                    if (keyNamesSource(property)) {
                        add(key)
                    }
                }
            }

        return rawPaths.map(source::stepsOf).toSet()
    }

    /** Returns whether the key of [property] names a property of the source, and not only one of the target. */
    private fun keyNamesSource(property: MappingProperty): Boolean {
        val isStoredVersionOfSource = property.storedVersion && source is MappingSide.External
        return property.custom || isStoredVersionOfSource
    }

    /** Returns the paths on the target side that are named by entries under `properties`. */
    private fun namedInTarget(): Set<PropertyPath> {
        val storedVersionSteps =
            if (target is MappingSide.Internal) {
                mapping.properties
                    .filterValues { it.storedVersion }
                    .keys
                    .map(target::stepsOf)
                    .toSet()
            } else {
                emptySet()
            }

        return entry.targetSteps - storedVersionSteps
    }

    /** Returns the path of each property on [side] (and nested properties) that is neither named nor ignored. */
    private fun findUnnamedPaths(
        side: MappingSide,
        namedPaths: Set<PropertyPath>,
    ): List<String> {
        val ignoredPaths = mapping.ignore.map(side::stepsOf).toSet()
        return collectUnnamed(
            place = places.of(side),
            parentPath = emptyList(),
            namedPaths = namedPaths,
            ignoredPaths = ignoredPaths,
        )
    }

    private fun collectUnnamed(
        place: MappingPlace,
        parentPath: PropertyPath,
        namedPaths: Set<PropertyPath>,
        ignoredPaths: Set<PropertyPath>,
    ): List<String> =
        buildList {
            for (name in place.names) {
                val currentPath = parentPath + name
                when {
                    currentPath in ignoredPaths || currentPath in namedPaths -> {
                        // nothing
                    }
                    namedPaths.any { it.isAtOrUnder(currentPath) } -> {
                        place.inside(name)?.let { nestedPlace ->
                            addAll(collectUnnamed(nestedPlace, currentPath, namedPaths, ignoredPaths))
                        }
                    }
                    else -> {
                        add(currentPath.joinToString("."))
                    }
                }
            }
        }
}
