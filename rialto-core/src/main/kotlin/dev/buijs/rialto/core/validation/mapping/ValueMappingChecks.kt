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
import dev.buijs.rialto.core.model.Property
import dev.buijs.rialto.core.model.PropertyMapping
import dev.buijs.rialto.core.model.SourcePath
import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.core.model.Values
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.format.Pointer

/**
 * The values of one mapping entry that correspond only as declared (`RIALTO-P050`):
 * - the members of an enum mapped without `converter` or `custom` (M3.5), where a key or `source` path ends, also
 *   through a path key: never by equal name, each value of the input has a counterpart in `members`, or `fallback`
 *   or `unknown: keep` covers the rest. An enum of the contract or a string schema with `enum` makes it an enum
 *   mapping, also between two schemas; a contract `string` and a string schema without `enum` are open;
 * - the discriminator values of a union (M3.10): `variants` maps each value of the source onto one of the target.
 */
internal class ValueMappingChecks(
    private val context: CheckContext,
    private val mapping: Mapping,
    private val source: MappingSide,
    private val target: MappingSide,
    private val at: Pointer,
) {
    private val types = ContractTypes(context.contract)

    /**
     * The values one side of an enum mapping holds: [closed] when they are only [members] (a closed enum or a
     * string schema with `enum`), open when other values occur (an extensible enum, or a string schema without
     * `enum`). The members of an open string schema are unknown: empty.
     */
    private data class Members(
        val closed: Boolean,
        val members: List<String>,
        val label: String,
    )

    fun run() {
        // Each key, and each target property mapped by its name alone.
        val keys = mapping.properties.keys + target.names.filter { it !in mapping.properties }
        keys.forEach { name ->
            val entry = mapping.properties[name] ?: PropertyMapping()
            val converted = entry.custom || entry.converter != null
            if (!converted && entry.source !is SourcePath.Forms) {
                enum(name, entry.sourcePath ?: name, entry)
            }
        }

        if ((source as? MappingSide.Internal)?.union != null || (target as? MappingSide.Internal)?.union != null) {
            union()
        }
    }

    private fun error(
        message: String,
        pointer: Pointer,
        requirement: String = "M3.5",
    ) = context.error(Code.VALUE_MAPPING, message, pointer.text, requirement = requirement)

    /** M3.5: the enum at the key or path [name] of the target, from the path [sourceName] of the source. */
    private fun enum(
        name: String,
        sourceName: String,
        entry: PropertyMapping,
    ) {
        val input = values(source, sourceName)
        val output = values(target, name)
        // An enum mapping: one side is an enum of the contract, or a string schema with `enum` (closed).
        val contractEnum = isEnum(source, sourceName) || isEnum(target, name)
        val schemaEnum = input?.closed == true || output?.closed == true
        val enum = contractEnum || schemaEnum
        val ignored = name in mapping.ignore || sourceName in mapping.ignore
        if (input == null || output == null) {
            return
        }

        if (!enum || ignored) {
            return
        }

        val entryAt = if (name in mapping.properties) at / Keys.PROPERTIES / name else at
        names(entry, input, output, entryAt)
        val both = mapping.direction == Values.BOTH
        if (mapping.direction != Values.TO_SOURCE) {
            direction(name, entry.members.keys, entry.fallback, entry.keepsUnknown, input, output, entryAt)
        }

        if (mapping.direction != Values.TO_TARGET) {
            // In a both mapping the fallback applies toward the target only.
            val fallback = entry.fallback.takeUnless { both }
            direction(name, entry.members.values.toSet(), fallback, entry.keepsUnknown, output, input, entryAt)
        }

        val oneToOne =
            entry.members.values
                .toSet()
                .size == entry.members.size
        if (both && !oneToOne) {
            error(
                message = "The members of '$name' are not one-to-one, as a both mapping needs",
                pointer = entryAt / MEMBERS,
            )
        }

        val closedOntoOpen = input.closed && !output.closed
        if (both && closedOntoOpen) {
            error(
                message = "'$name' maps the closed ${input.label} onto the open ${output.label} in a both mapping: a " +
                    "value the target adds has no counterpart in the source",
                pointer = entryAt,
            )
        }
    }

    /** Each name in `members` and `fallback` is a member of its side. */
    private fun names(
        entry: PropertyMapping,
        input: Members,
        output: Members,
        entryAt: Pointer,
    ) {
        fun check(
            member: String,
            side: Members,
            pointer: Pointer,
        ) {
            if (side.closed || side.members.isNotEmpty()) {
                if (member !in side.members) {
                    error(message = "'$member' is not a member of the ${side.label}", pointer = pointer)
                }
            }
        }

        entry.members.forEach { (from, to) ->
            check(from, input, entryAt / MEMBERS / from)
            check(to, output, entryAt / MEMBERS / from)
        }

        // Toward the source only, the fallback is a member of the source.
        val fallbackSide = if (mapping.direction == Values.TO_SOURCE) input else output
        entry.fallback?.let { check(it, fallbackSide, entryAt / FALLBACK) }
    }

    /**
     * One direction from [input] to [output]: every input value has a counterpart, or what others become is declared.
     */
    private fun direction(
        name: String,
        mapped: Set<String>,
        fallback: String?,
        keep: Boolean,
        input: Members,
        output: Members,
        entryAt: Pointer,
    ) {
        val missing = input.members.filter { it !in mapped }
        val unmapped = input.closed && missing.isNotEmpty()
        if (unmapped && fallback == null) {
            error(
                message = "'$name' leaves $missing of the ${input.label} without a counterpart; equal names do not " +
                    "correspond",
                pointer = entryAt,
            )
        }

        val undeclared = fallback == null && !keep
        if (!input.closed && undeclared) {
            error(
                message = "'$name' reads the open ${input.label}, so it declares what other values become: fallback, " +
                    "or unknown: keep",
                pointer = entryAt,
            )
        }

        if (keep && output.closed) {
            error(
                message = "'$name' keeps unknown values, but the ${output.label} is closed",
                pointer = entryAt / UNKNOWN,
            )
        }
    }

    /** The values at the path [name] of [side] when it is an enum or a string; null otherwise. */
    private fun values(
        side: MappingSide,
        name: String,
    ): Members? =
        when (side) {
            is MappingSide.Internal -> {
                val property = property(side, name)
                val label = "${side.reference}.$name"
                when (val declaration = property?.let { types.declarationOf(it.typeExpression) }) {
                    is TypeDecl.Enum -> Members(!declaration.extensible, declaration.members, "enum of $label")
                    else -> Members(false, emptyList(), "string $label").takeIf { property?.type == STRING }
                }
            }
            is MappingSide.External -> {
                val schema = side.at(name)
                val members = schema?.path(ENUM)?.values()?.map { it.asString("") }
                val label = "values of ${side.reference}/$name"
                when {
                    schema == null -> null
                    schema.has(ENUM) -> Members(true, members!!, label)
                    STRING in side.schema.typesOf(schema) -> Members(false, emptyList(), label)
                    else -> null
                }
            }
        }

    private fun isEnum(
        side: MappingSide,
        name: String,
    ): Boolean =
        side is MappingSide.Internal &&
            property(side, name)?.let { types.declarationOf(it.typeExpression) } is TypeDecl.Enum

    /** The contract property at the path [name] of [side]: a property, or `<p>.<q>`, `q` of the type of `p`. */
    private fun property(
        side: MappingSide.Internal,
        name: String,
    ): Property? = types.resolvePath(side.reference, name)?.property

    /** M3.10: `variants` maps each discriminator value of the source onto one of the target. */
    private fun union() {
        val variantsAt = at / Keys.VARIANTS
        if (mapping.variants.isEmpty()) {
            error(
                message = "A union mapping declares variants, from each discriminator value of the source to one of " +
                    "the target; equal values do not correspond",
                pointer = at,
                requirement = "M3.10",
            )
            return
        }

        val sourceValues = discriminatorValues(source)
        val targetValues = discriminatorValues(target)
        sourceValues.orEmpty().filter { it !in mapping.variants }.forEach { value ->
            error(
                message = "Discriminator value '$value' of ${source.reference} has no counterpart in variants",
                pointer = variantsAt,
                requirement = "M3.10",
            )
        }

        mapping.variants.forEach { (from, to) ->
            if (sourceValues != null && from !in sourceValues) {
                error(
                    message = "'$from' is not a discriminator value of ${source.reference}",
                    pointer = variantsAt / from,
                    requirement = "M3.10",
                )
            }

            if (targetValues != null && to !in targetValues) {
                error(
                    message = "'$to' is not a discriminator value of ${target.reference}",
                    pointer = variantsAt / from,
                    requirement = "M3.10",
                )
            }
        }
    }

    /** The discriminator values of a union side, or null when the side does not declare them. */
    private fun discriminatorValues(side: MappingSide): Set<String>? =
        when (side) {
            is MappingSide.Internal -> side.union?.variants?.keys
            is MappingSide.External -> side.schema.discriminatorValues()
        }

    private companion object {
        const val MEMBERS = "members"
        const val FALLBACK = "fallback"
        const val UNKNOWN = "unknown"
        const val ENUM = "enum"
        const val STRING = "string"
    }
}
