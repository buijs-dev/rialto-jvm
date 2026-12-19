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
import dev.buijs.rialto.core.api.model.MappingSourcePath
import dev.buijs.rialto.core.api.model.PropertyRelation
import dev.buijs.rialto.core.api.model.TypeDecl
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks that the names one mapping entry uses exist (M2.8, M2.9, M2.10, `RIALTO-P025`).
 *
 * Each key under `properties` names a property of the target, whatever the direction. The exceptions: a
 * `custom: true` key in a `toSource` or `both` entry may name a property only the source has, a `version: stored` key
 * names one of the external side, and a path key `<p>.<q>` names a property `q` of a to-one owned child or value
 * object `p` of the target. Each `source` path starts with a property of the source, each `ignore` starts with a
 * property of either side, and `version: stored` relates an external schema to an entity with a stored version.
 *
 * A `presence` entry is judged by [MappingPresenceChecks] instead, and what the names cover by [MappingCoverageChecks].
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
            val name = path.substringBefore('.')
            if (name !in source.names && name !in target.names) {
                error(
                    message = "Ignored '$path' is a property of neither ${source.reference} nor ${target.reference}",
                    pointer = at / IGNORE / index,
                )
            }
        }
    }

    private fun error(
        message: String,
        pointer: Pointer,
        hint: String? = null,
        requirement: String = "M2.8",
    ) = context.error(Code.MAPPING_COVERAGE, message, pointer.text, hint, requirement)

    /** Checks that a key names a property of the target, or of the source for a `custom: true` key toward it. */
    private fun key(keyed: Keyed) {
        val key = keyed.key
        val towardSource = keyed.entry.custom && mapping.direction != ContractValues.TO_TARGET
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

    /** Checks that each `source` path of an entry, one or one per form, starts with a property of the source. */
    private fun sourcePaths(keyed: Keyed) {
        val declared = keyed.entry.source
        val forms = declared is MappingSourcePath.Forms
        declared?.paths.orEmpty().forEachIndexed { position, path ->
            if (path.substringBefore('.') !in source.names) {
                val sourceAt =
                    if (forms) {
                        keyed.at / ContractKeys.SOURCE / FORMS[position]
                    } else {
                        keyed.at /
                            ContractKeys.SOURCE
                    }

                error(
                    message =
                        "'$path' (source of '${keyed.key}') does not start with a property of the source " +
                            source.reference,
                    pointer = sourceAt,
                )
            }
        }
    }

    /**
     * Checks a path key `<p>.<q>` (M2.10).
     *
     * The target must be a contract type, `p` one of its properties that is a to-one owned child or a value object
     * with properties (not a wrapper), and `q` a property of the type of `p`.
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
     * One side must be an external schema that has the key as a property, and the other side an entity, or a shape or
     * projection of one, whose storage declares a version.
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
        const val IGNORE = "ignore"
        val FORMS = listOf(ContractKeys.IDENTITY, ContractKeys.COMMAND)
    }
}
