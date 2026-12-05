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

package dev.buijs.rialto.core.validation.mapping

import dev.buijs.rialto.core.diagnostics.Code
import dev.buijs.rialto.core.model.Keys
import dev.buijs.rialto.core.model.Mapping
import dev.buijs.rialto.core.model.PropertyMapping
import dev.buijs.rialto.core.model.Relation
import dev.buijs.rialto.core.model.SourcePath
import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.core.model.Values
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.format.Pointer

/**
 * The names and coverage of one mapping entry (M2.8, M2.9, M2.10, `RIALTO-P025`):
 * - each key under `properties` names a property of the target, whatever the direction; a `custom: true` key in a
 *   `toSource` or `both` entry may name a property only the source has, a `version: stored` key names one of the
 *   external side, and a path key `<p>.<q>` names a property `q` of a to-one owned child or value object `p`;
 * - each `source` starts with a property of the source, and each `ignore` names a property of either side;
 * - in each direction, each required property of the output is covered, and toward the source no two entries fill
 *   the same path, or one a path inside the other's (C5.2);
 * - `version: stored` relates an external schema to an entity with a stored version.
 *
 * A `presence` entry is judged by [PresenceChecks].
 */
internal class MappingCoverage(
    private val context: CheckContext,
    private val mapping: Mapping,
    private val source: MappingSide,
    private val target: MappingSide,
    private val at: Pointer,
) {
    private val contract = context.contract
    private val types = ContractTypes(contract)

    fun run() {
        mapping.properties.forEach { (key, entry) ->
            val keyAt = at / Keys.PROPERTIES / key
            when {
                entry.presence != null -> Unit
                entry.storedVersion -> storedVersion(key, keyAt)
                '.' in key -> pathKey(key, keyAt)
                else -> key(key, entry, keyAt)
            }

            sourcePaths(key, entry, keyAt)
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

        if (mapping.direction != Values.TO_SOURCE) {
            coverage(toTarget = true)
        }

        if (mapping.direction != Values.TO_TARGET) {
            coverage(toTarget = false)
            competing()
        }
    }

    private fun error(
        message: String,
        pointer: Pointer,
        hint: String? = null,
        requirement: String = "M2.8",
    ) = context.error(Code.MAPPING_COVERAGE, message, pointer.text, hint, requirement)

    /** A key names a property of the target; with `custom: true` toward the source also one of the source only. */
    private fun key(
        key: String,
        entry: PropertyMapping,
        keyAt: Pointer,
    ) {
        val towardSource = entry.custom && mapping.direction != Values.TO_TARGET
        val sourceOnly = towardSource && key in source.names
        if (key !in target.names && !sourceOnly) {
            error(
                message = "'$key' under properties is not a property of the target ${target.reference}",
                pointer = keyAt,
                hint = "A key names a property of the target, whatever the direction; 'source' names the path on the " +
                    "source side",
            )
        }
    }

    /** Each `source` path, one or one per form, starts with a property of the source. */
    private fun sourcePaths(
        key: String,
        entry: PropertyMapping,
        keyAt: Pointer,
    ) {
        val forms = entry.source is SourcePath.Forms
        entry.source?.paths.orEmpty().forEachIndexed { position, path ->
            if (path.substringBefore('.') !in source.names) {
                val sourceAt = if (forms) keyAt / Keys.SOURCE / FORMS[position] else keyAt / Keys.SOURCE
                error(
                    message = "'$path' (source of '$key') does not start with a property of the source " +
                        "${source.reference}",
                    pointer = sourceAt,
                )
            }
        }
    }

    /**
     * M2.10: a key `<p>.<q>` names a property `q` of `p`, a property of a contract target that is a to-one owned child
     * or a value object with properties.
     */
    private fun pathKey(
        key: String,
        keyAt: Pointer,
    ) {
        val (first, second) = key.split('.')
        if (target is MappingSide.External) {
            error(
                message = "Path key '$key' maps into the external schema ${target.reference}; the target of a path " +
                    "key is a contract type",
                pointer = keyAt,
                requirement = "M2.10",
            )
            return
        }

        val property = (target as MappingSide.Internal).properties[first]
        if (property == null) {
            error(
                message = "'$first' of '$key' is not a property of the target ${target.reference}",
                pointer = keyAt,
                requirement = "M2.10",
            )
            return
        }

        val properties =
            when (val declaration = types.declarationOf(property.typeExpression)) {
                is TypeDecl.Entity -> declaration.properties.takeIf { property.relation == Relation.OWNED }
                is TypeDecl.Value -> declaration.properties.takeIf { declaration.wraps == null }
                else -> null
            }

        if (properties == null) {
            error(
                message = "'$first' of ${target.reference} is not a to-one owned child or a value object, so '$key' " +
                    "cannot map into it",
                pointer = keyAt,
                requirement = "M2.10",
            )
        } else if (second !in properties) {
            error(
                message = "'$second' is not a property of '${property.type}' ('$key')",
                pointer = keyAt,
                requirement = "M2.10",
            )
        }
    }

    /** M2.9: `version: stored` names a property of the external side, and the other side's entity stores a version. */
    private fun storedVersion(
        key: String,
        keyAt: Pointer,
    ) {
        val external = listOf(target, source).filterIsInstance<MappingSide.External>()
        val other = listOf(target, source).filterIsInstance<MappingSide.Internal>().singleOrNull()
        if (external.isEmpty()) {
            error(
                message = "'$key' has version: stored, but neither side of the mapping is an external schema",
                pointer = keyAt,
                requirement = "M2.9",
            )
            return
        }

        if (external.none { key in it.names }) {
            error(
                message = "'$key' with version: stored is not a property of ${external.first().reference}",
                pointer = keyAt,
                requirement = "M2.9",
            )
        }

        val entity = other?.entity
        if (entity == null) {
            error(
                message = "'$key' has version: stored, but the other side is not an entity, or a shape or projection " +
                    "of one",
                pointer = keyAt,
                requirement = "M2.9",
            )
        } else if (contract.storage[entity]?.version == null) {
            error(
                message = "'$key' carries the stored version of '$entity', but storage.$entity declares no version",
                pointer = keyAt,
                hint = "Declare storage.$entity.version, the column of the version (P5.6)",
                requirement = "M2.9",
            )
        }
    }

    /**
     * Each required property of the output of one direction is covered: by the entry that produces it (with
     * `source`, `converter`, `custom: true` or `version: stored`), or by a property of the input with the same name
     * that is not ignored. In a mapping of a union variant, the variant's constant covers the discriminator.
     */
    private fun coverage(toTarget: Boolean) {
        val output = if (toTarget) target else source
        val input = if (toTarget) source else target
        val required = output.required ?: return
        val ignored = mapping.ignore.toSet()
        val discriminators = discriminators()
        required
            .filterNot { name ->
                val passedOn = name in input.names && name !in ignored
                val covered = produced(name, toTarget) || passedOn
                covered || name in discriminators
            }.forEach { name ->
                error(
                    message = "Required property '$name' of ${output.reference} has no coverage " +
                        "${if (toTarget) Values.TO_TARGET else Values.TO_SOURCE} from ${input.reference}",
                    pointer = at,
                    hint = "Map it under properties (source, converter, custom: true), or give ${input.reference} a " +
                        "property '$name' that is not ignored",
                )
            }
    }

    /**
     * C5.2: toward the source, each entry fills its `source` path, or the property of its key without one. Two
     * entries that fill the same path, or one a path inside the other's, compete: the mapping is ambiguous.
     */
    private fun competing() {
        val filled = mutableMapOf<String, String>()
        mapping.properties
            .filterValues { it.presence == null }
            .forEach { (key, entry) ->
                (entry.source?.paths ?: listOf(key)).distinct().forEach { path ->
                    val other = filled.entries.firstOrNull { (seen, _) -> overlaps(seen, path) }
                    if (other == null) {
                        filled[path] = key
                    } else {
                        error(
                            message = "'$key' and '${other.value}' both fill '$path' of ${source.reference} " +
                                "${Values.TO_SOURCE}",
                            pointer = at / Keys.PROPERTIES / key,
                            hint = "Map the property from one entry, or make the others toTarget only",
                            requirement = "C5.2",
                        )
                    }
                }
            }
    }

    /** Whether two paths are the same, or one is inside the other. */
    private fun overlaps(
        one: String,
        other: String,
    ): Boolean = inside(one, other) || inside(other, one)

    /** Whether [path] is [parent] or lies under it. */
    private fun inside(
        path: String,
        parent: String,
    ): Boolean = path == parent || path.startsWith("$parent.")

    /**
     * Whether an entry produces [name]: toward the target its key or a path under it, a presence flag included;
     * toward the source its `source`, or its key when it has no `source`.
     */
    private fun produced(
        name: String,
        toTarget: Boolean,
    ): Boolean =
        if (toTarget) {
            mapping.properties.keys.any { it == name || it.startsWith("$name.") }
        } else {
            mapping.properties.any { (key, entry) ->
                val paths = entry.source?.paths ?: listOf(key)
                entry.presence == null && paths.any { it.substringBefore('.') == name }
            }
        }

    /** The discriminator of each union one of the sides is a variant of. */
    private fun discriminators(): Set<String> =
        contract.types.values
            .filterIsInstance<TypeDecl.Union>()
            .filter { union -> union.variants.values.any { it == source.reference || it == target.reference } }
            .map { it.discriminator }
            .toSet()

    companion object {
        private const val IGNORE = "ignore"
        private val FORMS = listOf(Keys.IDENTITY, Keys.COMMAND)
    }
}
