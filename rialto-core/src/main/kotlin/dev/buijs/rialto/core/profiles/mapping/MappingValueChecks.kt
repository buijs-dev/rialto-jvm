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
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks the values of one mapping entry that correspond only as declared (`RIALTO-P050`).
 *
 * The members of an enum mapped without `converter` or `custom` never correspond by equal name (M3.5). Each value of
 * the input needs a counterpart in `members`, or `fallback` or `unknown: keep` covers the rest. This applies where a
 * key or `source` path ends, also through a path key, and to target properties mapped by name alone. An enum of the
 * contract or a string schema with `enum` makes it an enum mapping, also between two schemas; a contract `string` and
 * a string schema without `enum` are open. The discriminator of a variant is a constant, so it is never an enum here.
 *
 * The discriminator values of a union (M3.10) are checked by [MappingUnionChecks].
 */
internal class MappingValueChecks(
    private val context: CheckContext,
    entry: MappingEntry,
) {
    private val mapping = entry.mapping
    private val source = entry.source
    private val target = entry.target
    private val at = entry.at
    private val lookup = MappingMemberLookup(ContractTypes(context.contract))
    private val both = mapping.direction == ContractValues.BOTH
    private val sourceConstants = context.contract.discriminatorsOf(source)
    private val targetConstants = context.contract.discriminatorsOf(target)

    /** The enum mapping of the property [name], located at [at], from the values of [input] to those of [output]. */
    private class EnumEntry(
        val name: String,
        val entry: MappingProperty,
        val input: MappingMembers,
        val output: MappingMembers,
        val at: Pointer,
    )

    /**
     * One direction of an enum mapping, from [input] to [output].
     *
     * `members` gives the input values in [mapped] a counterpart, and [fallback], when set, is what the others become.
     */
    private class Direction(
        val input: MappingMembers,
        val output: MappingMembers,
        val mapped: Set<String>,
        val fallback: String?,
    )

    fun run() {
        // Each key, and each target property mapped by its name alone.
        val keys = mapping.properties.keys + target.names.filter { it !in mapping.properties }
        keys.forEach { name ->
            val entry = mapping.properties[name] ?: MappingProperty()
            if (byMembers(entry)) {
                enumAt(name, entry)?.let { check(it) }
            }
        }
    }

    private fun error(
        message: String,
        pointer: Pointer,
    ) = context.error(Code.VALUE_MAPPING, message, pointer.text, requirement = "M3.5")

    /**
     * Returns whether [entry] would map an enum by its members: no `custom`, one `source` path, and a direction the
     * mapping declares without a converter (M2.4).
     */
    private fun byMembers(entry: MappingProperty): Boolean {
        val custom = entry.custom || entry.source is MappingSourcePath.Forms
        val unconverted = towardTarget(entry) || towardSource(entry)
        return !custom && unconverted
    }

    /** Returns whether [entry] maps by its members toward the target: the mapping goes so, without a converter. */
    private fun towardTarget(entry: MappingProperty): Boolean =
        mapping.direction != ContractValues.TO_SOURCE && entry.converter?.toTarget == null

    /** Returns whether [entry] maps by its members toward the source: the mapping goes so, without a converter. */
    private fun towardSource(entry: MappingProperty): Boolean =
        mapping.direction != ContractValues.TO_TARGET && entry.converter?.toSource == null

    /** Returns the enum mapping at the key or path [name] of the target, or null when no enum is mapped there. */
    private fun enumAt(
        name: String,
        entry: MappingProperty,
    ): EnumEntry? {
        val sourceName = entry.sourcePath ?: name
        if (constant(name, sourceName) || !mapped(name, sourceName)) {
            return null
        }

        val input = lookup.of(source, sourceName) ?: return null
        val output = lookup.of(target, name) ?: return null
        return EnumEntry(name, entry, input, output, entryAt(name)).takeIf { listOf(input, output).any { it.enum } }
    }

    /** Returns whether a variant's discriminator is mapped: a constant of the variant, not an enum (K2.8). */
    private fun constant(
        name: String,
        sourceName: String,
    ): Boolean = sourceName in sourceConstants || name in targetConstants

    /** Returns where the entry of [name] is: at its key, or at the mapping when it is mapped by its name alone. */
    private fun entryAt(name: String): Pointer =
        if (name in mapping.properties) {
            at / ContractKeys.PROPERTIES / name
        } else {
            at
        }

    /**
     * Returns whether the path [name] of the target is mapped from the path [sourceName] of the source.
     *
     * Both must start with a property their side names, and neither may be ignored. A side has only the properties
     * it names: a shape those it selects, not every property of its source.
     */
    private fun mapped(
        name: String,
        sourceName: String,
    ): Boolean {
        val named = sourceName.substringBefore('.') in source.names && name.substringBefore('.') in target.names
        return named && listOf(name, sourceName).none { it in mapping.ignore }
    }

    /**
     * Checks one enum mapping (M3.5): its names, each direction the mapping declares without a converter, and what
     * `both` needs when neither direction has one.
     */
    private fun check(checked: EnumEntry) {
        val entry = checked.entry
        names(checked)
        if (towardTarget(entry)) {
            val toTarget =
                Direction(
                    input = checked.input,
                    output = checked.output,
                    mapped = entry.members.keys,
                    fallback = entry.fallback,
                )
            direction(checked, toTarget)
        }

        if (towardSource(entry)) {
            val toSource =
                Direction(
                    input = checked.output,
                    output = checked.input,
                    mapped = entry.members.values.toSet(),
                    // In a both mapping the fallback applies toward the target only.
                    fallback = entry.fallback.takeUnless { both },
                )
            direction(checked, toSource)
        }

        // Only a both mapping goes both ways. A converter in one direction undoes no members, so they need not go back
        // as they came.
        if (towardTarget(entry) && towardSource(entry)) {
            oneToOne(checked)
            closedOntoOpen(checked)
        }
    }

    /**
     * Checks that each name in `members` and `fallback` is a member of its side.
     *
     * The fallback is a member of the target, or of the source in a `toSource` mapping.
     */
    private fun names(checked: EnumEntry) {
        val entry = checked.entry
        entry.members.forEach { (from, to) ->
            member(from, checked.input, checked.at / ContractKeys.MEMBERS / from)
            member(to, checked.output, checked.at / ContractKeys.MEMBERS / from)
        }

        // Toward the source only, the fallback is a member of the source.
        val fallbackSide = if (mapping.direction == ContractValues.TO_SOURCE) checked.input else checked.output
        entry.fallback?.let { member(it, fallbackSide, checked.at / FALLBACK) }
    }

    /** Checks that [member] is a member of [side], when the members of the side are known. */
    private fun member(
        member: String,
        side: MappingMembers,
        pointer: Pointer,
    ) {
        if (side.known && member !in side.members) {
            error(message = "'$member' is not a member of the ${side.label}", pointer = pointer)
        }
    }

    /** Checks one direction: every input value has a counterpart, or what the others become is declared. */
    private fun direction(
        checked: EnumEntry,
        direction: Direction,
    ) {
        counterparts(checked, direction)
        others(checked, direction)
        kept(checked, direction)
    }

    /** Checks that every value of a closed input has a counterpart, or that a fallback covers the rest. */
    private fun counterparts(
        checked: EnumEntry,
        direction: Direction,
    ) {
        val input = direction.input
        val missing = input.members.filter { it !in direction.mapped }
        val unmapped = input.closed && missing.isNotEmpty()
        if (unmapped && direction.fallback == null) {
            error(
                message =
                    "'${checked.name}' leaves $missing of the ${input.label} without a counterpart; equal names " +
                        "do not correspond",
                pointer = checked.at,
            )
        }
    }

    /** Checks that an open input declares what its other values become: `fallback`, or `unknown: keep`. */
    private fun others(
        checked: EnumEntry,
        direction: Direction,
    ) {
        val undeclared = direction.fallback == null && !checked.entry.keepsUnknown
        if (!direction.input.closed && undeclared) {
            error(
                message =
                    "'${checked.name}' reads the open ${direction.input.label}, so it declares what other values " +
                        "become: fallback, or unknown: keep",
                pointer = checked.at,
            )
        }
    }

    /** Checks that `unknown: keep` is not used toward a closed output. */
    private fun kept(
        checked: EnumEntry,
        direction: Direction,
    ) {
        if (checked.entry.keepsUnknown && direction.output.closed) {
            error(
                message = "'${checked.name}' keeps unknown values, but the ${direction.output.label} is closed",
                pointer = checked.at / UNKNOWN,
            )
        }
    }

    /** Checks that the members of a both mapping are one-to-one; [check] calls it for such a mapping only. */
    private fun oneToOne(checked: EnumEntry) {
        val members = checked.entry.members
        if (members.values.toSet().size != members.size) {
            error(
                message = "The members of '${checked.name}' are not one-to-one, as a both mapping needs",
                pointer = checked.at / ContractKeys.MEMBERS,
            )
        }
    }

    /** Checks that a both mapping does not map a closed source onto an open target; [check] calls it for one only. */
    private fun closedOntoOpen(checked: EnumEntry) {
        if (checked.input.closed && !checked.output.closed) {
            error(
                message =
                    "'${checked.name}' maps the closed ${checked.input.label} onto the open " +
                        "${checked.output.label} in a both mapping: a value the target adds has no counterpart " +
                        "in the source",
                pointer = checked.at,
            )
        }
    }

    private companion object {
        const val FALLBACK = "fallback"
        const val UNKNOWN = "unknown"
    }
}
