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
import dev.buijs.rialto.core.model.api.MappingProperty
import dev.buijs.rialto.core.model.api.MappingSourcePath
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks that the names in one mapping entry exist (M2.8, M2.9, M2.10, `RIALTO-P025`).
 *
 * **Keys.** Each key under `properties` names a property of the target, whatever the direction. There are three
 * exceptions:
 * - A `custom: true` key in a `toSource` or `both` entry may name a property that only the source has.
 * - A `version: stored` key names a property of the external schema. The other side must be an entity with a stored
 *   version.
 * - A path key `<p>.<q>` names a property `q` of `p`, a to-one owned child or value object of the target.
 *
 * **Paths.** Each `source` path names a property of the source, and each `ignore` path a property of either side. On a
 * contract side, every step of the path must exist. In a schema, only the first name is checked.
 *
 * **Ignored properties.** A property is either mapped or ignored, never both. An entry for a part of it maps it too.
 *
 * **Other checks.** [MappingPresenceChecks] checks the `presence` entries. [MappingCoverageChecks] checks whether the
 * entry covers all required properties, and [MappingUnnamedChecks] whether it names every property.
 */
internal class MappingNameChecks(
    private val context: CheckContext,
    private val entry: MappingEntry,
) {
    private val mapping = entry.mapping
    private val source = entry.source
    private val target = entry.target
    private val at = entry.at
    private val contract = context.contract
    private val types = ContractTypes(contract)

    /** The [property] under [key] of `properties`, located at [at]. */
    private class PropertyEntry(
        val key: String,
        val property: MappingProperty,
        val at: Pointer,
    )

    fun run() {
        for ((key, property) in mapping.properties) {
            val propertyEntry = PropertyEntry(key, property, at / ContractKeys.PROPERTIES / key)
            when {
                property.presence != null -> Unit
                property.storedVersion -> checkStoredVersion(propertyEntry)
                key in entry.pathKeys -> checkPathKey(propertyEntry)
                else -> checkKey(propertyEntry)
            }

            checkSourcePaths(propertyEntry)
        }

        mapping.ignore.forEachIndexed { index, path ->
            checkIgnoredPath(path, at / ContractKeys.IGNORE / index)
        }
    }

    /**
     * Checks that the ignored [path] names a property of a side, and that no entry maps that property (M2.8).
     *
     * Both sides can have a property with this name. The path is then only wrong when the entries map both. For
     * example: `note: {source: extra}` with `ignore: [note]` leaves out the `note` of the source.
     */
    private fun checkIgnoredPath(
        path: String,
        pointer: Pointer,
    ) {
        val valueEntries = mapping.properties.filterValues(::mapsValue)
        val mappedSourcePaths = valueEntries.values.mapNotNull { it.source }.flatMap { it.paths }
        val mappedTargetPaths = valueEntries.keys

        val matchingSides =
            listOf(source to mappedSourcePaths, target to mappedTargetPaths)
                .filter { (side, _) -> resolvesOn(side, path) }

        if (matchingSides.isEmpty()) {
            reportError(
                message = "Ignored '$path' is a property of neither ${source.reference} nor ${target.reference}",
                pointer = pointer,
            )
            return
        }

        // An entry for `address.city` maps `address` too, as it fills or reads a part of it.
        val conflictingPaths =
            matchingSides.mapNotNull { (side, mappedPaths) ->
                val ignoredSteps = side.stepsOf(path)
                mappedPaths.find { mappedPath -> side.stepsOf(mappedPath).isAtOrUnder(ignoredSteps) }
            }

        if (conflictingPaths.size == matchingSides.size) {
            reportError(
                message = "'$path' is ignored, but an entry under properties maps '${conflictingPaths.first()}'",
                pointer = pointer,
                hint = "Leave it out of ignore, or remove the entry",
            )
        }
    }

    /**
     * Returns whether [property] passes on the value of a property.
     *
     * Authored code (`custom: true`), a presence flag and a stored version do not, so the property may be ignored.
     */
    private fun mapsValue(property: MappingProperty): Boolean {
        val isSuppliedOtherwise = property.custom || property.storedVersion
        return !isSuppliedOtherwise && property.presence == null
    }

    private fun reportError(
        message: String,
        pointer: Pointer,
        hint: String? = null,
        requirement: String = "M2.8",
    ) = context.error(Code.MAPPING_COVERAGE, message, pointer.text, hint, requirement)

    /**
     * Checks that a key names a property of the target.
     *
     * A `custom: true` key in a mapping toward the source may name a property of the source instead.
     */
    private fun checkKey(propertyEntry: PropertyEntry) {
        val key = propertyEntry.key
        val mayNameSource = propertyEntry.property.custom && mapping.direction.towardSource
        val isSourceOnlyCustomKey = mayNameSource && key in source.names
        if (key !in target.names && !isSourceOnlyCustomKey) {
            reportError(
                message = "'$key' under properties is not a property of the target ${target.reference}",
                pointer = propertyEntry.at,
                hint =
                    "A key names a property of the target, whatever the direction; 'source' names the path on the " +
                        "source side",
            )
        }
    }

    /**
     * Returns whether [path] names a property of [side] (M2.8).
     *
     * On a contract side, each step of the path must exist. For a union, it is enough that the path exists in one of
     * the variants. In a schema, only the first name is checked, because a schema need not declare every property it
     * admits.
     */
    private fun resolvesOn(
        side: MappingSide,
        path: String,
    ): Boolean {
        if (side.stepsOf(path).first() !in side.names) {
            return false
        }

        if ('.' !in path || side !is MappingSide.Internal) {
            return true
        }

        val owners = side.union?.variants?.values ?: listOf(side.reference)
        return owners.any { types.resolvePath(it, path) != null }
    }

    /**
     * Checks that each `source` path of an entry exists on the source, as [resolvesOn] defines it.
     *
     * An entry has one path, or one path per form.
     */
    private fun checkSourcePaths(propertyEntry: PropertyEntry) {
        val declaredSource = propertyEntry.property.source ?: return
        val isFormBased = declaredSource is MappingSourcePath.Forms
        declaredSource.paths.forEachIndexed { position, path ->
            if (!resolvesOn(source, path)) {
                val sourcePointer =
                    if (isFormBased) {
                        propertyEntry.at / ContractKeys.SOURCE / FORMS[position]
                    } else {
                        propertyEntry.at / ContractKeys.SOURCE
                    }

                reportError(
                    message =
                        "'$path' (source of '${propertyEntry.key}') does not name a property of the source " +
                            source.reference,
                    pointer = sourcePointer,
                )
            }
        }
    }

    /**
     * Checks a path key `<p>.<q>` (M2.10).
     *
     * The target must be a contract type with a property `p`. That property is a to-one owned child, or a value object
     * with properties of its own, so not a wrapper. The type of `p` must have a property `q`. The entry must have a
     * `source`.
     */
    private fun checkPathKey(propertyEntry: PropertyEntry) {
        val key = propertyEntry.key
        val names = key.split('.')
        if (names.size > 2 || propertyEntry.property.source == null) {
            reportError(
                message = "Path key '$key' must have exactly two names and a source",
                pointer = propertyEntry.at,
                requirement = "M2.10",
            )
            return
        }

        val (first, second) = names

        val property = (target as MappingSide.Internal).properties[first]
        if (property == null) {
            reportError(
                message = "'$first' of '$key' is not a property of the target ${target.reference}",
                pointer = propertyEntry.at,
                requirement = "M2.10",
            )
            return
        }

        val nestedProperties = types.filledInside(property)
        if (nestedProperties == null) {
            reportError(
                message =
                    "'$first' of ${target.reference} is not a to-one owned child or a value object, so '$key' " +
                        "cannot map into it",
                pointer = propertyEntry.at,
                requirement = "M2.10",
            )
        } else if (second !in nestedProperties) {
            reportError(
                message = "'$second' is not a property of '${property.type}' ('$key')",
                pointer = propertyEntry.at,
                requirement = "M2.10",
            )
        }
    }

    /**
     * Checks a `version: stored` key (M2.9).
     *
     * One side must be an external schema that has the key as a property. The other side must be an entity, or a shape
     * or projection of an entity. The storage of that entity must declare a version.
     */
    private fun checkStoredVersion(propertyEntry: PropertyEntry) {
        val key = propertyEntry.key
        val externalSides = listOf(target, source).filterIsInstance<MappingSide.External>()
        val internalSide = listOf(target, source).filterIsInstance<MappingSide.Internal>().singleOrNull()
        if (externalSides.isEmpty()) {
            reportError(
                message = "'$key' has version: stored, but neither side of the mapping is an external schema",
                pointer = propertyEntry.at,
                requirement = "M2.9",
            )
            return
        }

        if (externalSides.none { key in it.names }) {
            reportError(
                message = "'$key' with version: stored is not a property of ${externalSides.first().reference}",
                pointer = propertyEntry.at,
                requirement = "M2.9",
            )
        }

        val entity = internalSide?.entity
        if (entity == null) {
            reportError(
                message =
                    "'$key' has version: stored, but the other side is not an entity, or a shape or projection " +
                        "of one",
                pointer = propertyEntry.at,
                requirement = "M2.9",
            )
        } else if (contract.storage[entity]?.version == null) {
            reportError(
                message = "'$key' carries the stored version of '$entity', but storage.$entity declares no version",
                pointer = propertyEntry.at,
                hint = "Declare storage.$entity.version, the column of the version (P5.6)",
                requirement = "M2.9",
            )
        }
    }

    private companion object {
        val FORMS = listOf(ContractKeys.IDENTITY, ContractKeys.COMMAND)
    }
}
