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
import dev.buijs.rialto.core.model.api.PropertyRelation
import dev.buijs.rialto.core.model.api.TypeDecl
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
 * entry covers all required properties.
 */
internal class MappingNameChecks(
    private val context: CheckContext,
    entry: MappingEntry,
) {
    private val mapping = entry.mapping
    private val source = entry.source
    private val target = entry.target
    private val at = entry.at
    private val contract = context.contract
    private val types = ContractTypes(contract)

    /** The [entry] under the key [key] of `properties`, located at [at]. */
    private class Keyed(
        val key: String,
        val entry: MappingProperty,
        val at: Pointer,
    )

    fun run() {
        mapping.properties.forEach { (key, entry) ->
            val keyed = Keyed(key, entry, at / ContractKeys.PROPERTIES / key)
            when {
                entry.presence != null -> Unit
                entry.storedVersion -> storedVersion(keyed)
                '.' in key -> pathKey(keyed)
                else -> key(keyed)
            }

            sourcePaths(keyed)
        }

        mapping.ignore.forEachIndexed { index, path ->
            ignored(path, at / ContractKeys.IGNORE / index)
        }
    }

    /**
     * Checks that the ignored [path] names a property of a side, and that no entry maps that property (M2.8).
     *
     * Both sides can have a property with this name. The path is then only wrong when the entries map both. For
     * example: `note: {source: extra}` with `ignore: [note]` leaves out the `note` of the source.
     */
    private fun ignored(
        path: String,
        pointer: Pointer,
    ) {
        val valued = mapping.properties.filterValues(::mapsValue)
        val sides =
            listOf(
                source to valued.flatMap { (key, entry) -> entry.source?.paths ?: listOf(key) },
                target to valued.keys,
            ).filter { (side, _) -> resolves(side, path) }

        // An entry for `address.city` maps `address` too, as it fills or reads a part of it.
        val conflicts = sides.mapNotNull { (_, mapped) -> mapped.find { "$it.".startsWith("$path.") } }
        if (sides.isEmpty()) {
            error(
                message = "Ignored '$path' is a property of neither ${source.reference} nor ${target.reference}",
                pointer = pointer,
            )
        } else if (conflicts.size == sides.size) {
            error(
                message = "'$path' is ignored, but an entry under properties maps '${conflicts.first()}'",
                pointer = pointer,
                hint = "Leave it out of ignore, or remove the entry",
            )
        }
    }

    /**
     * Returns whether [entry] passes on the value of a property.
     *
     * Authored code (`custom: true`), a presence flag and a stored version do not, so the property may be ignored.
     */
    private fun mapsValue(entry: MappingProperty): Boolean {
        val suppliedOtherwise = entry.custom || entry.storedVersion
        return !suppliedOtherwise && entry.presence == null
    }

    private fun error(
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
    private fun key(keyed: Keyed) {
        val key = keyed.key
        val towardSource = keyed.entry.custom && mapping.direction.towardSource
        val sourceOnly = towardSource && key in source.names
        if (key !in target.names && !sourceOnly) {
            error(
                message = "'$key' under properties is not a property of the target ${target.reference}",
                pointer = keyed.at,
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
    private fun resolves(
        side: MappingSide,
        path: String,
    ): Boolean {
        if (path.substringBefore('.') !in side.names) {
            return false
        }

        if ('.' !in path || side !is MappingSide.Internal) {
            return true
        }

        val owners = side.union?.variants?.values ?: listOf(side.reference)
        return owners.any { types.resolvePath(it, path) != null }
    }

    /**
     * Checks that each `source` path of an entry exists on the source, as [resolves] defines it.
     *
     * An entry has one path, or one path per form.
     */
    private fun sourcePaths(keyed: Keyed) {
        val declared = keyed.entry.source
        val forms = declared is MappingSourcePath.Forms
        declared?.paths.orEmpty().forEachIndexed { position, path ->
            if (!resolves(source, path)) {
                val sourceAt =
                    if (forms) {
                        keyed.at / ContractKeys.SOURCE / FORMS[position]
                    } else {
                        keyed.at /
                            ContractKeys.SOURCE
                    }

                error(
                    message =
                        "'$path' (source of '${keyed.key}') does not name a property of the source ${source.reference}",
                    pointer = sourceAt,
                )
            }
        }
    }

    /**
     * Checks a path key `<p>.<q>` (M2.10).
     *
     * The target must be a contract type with a property `p`. That property is a to-one owned child, or a value object
     * with properties of its own, so not a wrapper. The type of `p` must have a property `q`.
     */
    private fun pathKey(keyed: Keyed) {
        val key = keyed.key
        val (first, second) = key.split('.')
        if (target is MappingSide.External) {
            error(
                message =
                    "Path key '$key' maps into the external schema ${target.reference}; the target of a path " +
                        "key is a contract type",
                pointer = keyed.at,
                requirement = "M2.10",
            )
            return
        }

        val property = (target as MappingSide.Internal).properties[first]
        if (property == null) {
            error(
                message = "'$first' of '$key' is not a property of the target ${target.reference}",
                pointer = keyed.at,
                requirement = "M2.10",
            )
            return
        }

        val properties =
            when (val declaration = types.declarationOf(property.typeExpression)) {
                is TypeDecl.Entity -> declaration.properties.takeIf { property.relation == PropertyRelation.OWNED }
                is TypeDecl.Value -> declaration.properties.takeIf { declaration.wraps == null }
                else -> null
            }

        if (properties == null) {
            error(
                message =
                    "'$first' of ${target.reference} is not a to-one owned child or a value object, so '$key' " +
                        "cannot map into it",
                pointer = keyed.at,
                requirement = "M2.10",
            )
        } else if (second !in properties) {
            error(
                message = "'$second' is not a property of '${property.type}' ('$key')",
                pointer = keyed.at,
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
    private fun storedVersion(keyed: Keyed) {
        val key = keyed.key
        val external = listOf(target, source).filterIsInstance<MappingSide.External>()
        val other = listOf(target, source).filterIsInstance<MappingSide.Internal>().singleOrNull()
        if (external.isEmpty()) {
            error(
                message = "'$key' has version: stored, but neither side of the mapping is an external schema",
                pointer = keyed.at,
                requirement = "M2.9",
            )
            return
        }

        if (external.none { key in it.names }) {
            error(
                message = "'$key' with version: stored is not a property of ${external.first().reference}",
                pointer = keyed.at,
                requirement = "M2.9",
            )
        }

        val entity = other?.entity
        if (entity == null) {
            error(
                message =
                    "'$key' has version: stored, but the other side is not an entity, or a shape or projection " +
                        "of one",
                pointer = keyed.at,
                requirement = "M2.9",
            )
        } else if (contract.storage[entity]?.version == null) {
            error(
                message = "'$key' carries the stored version of '$entity', but storage.$entity declares no version",
                pointer = keyed.at,
                hint = "Declare storage.$entity.version, the column of the version (P5.6)",
                requirement = "M2.9",
            )
        }
    }

    private companion object {
        val FORMS = listOf(ContractKeys.IDENTITY, ContractKeys.COMMAND)
    }
}
