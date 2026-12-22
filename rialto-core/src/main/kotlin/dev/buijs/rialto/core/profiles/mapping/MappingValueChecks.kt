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
 * Checks which enum members correspond in one mapping entry (M3.5, `RIALTO-P050`).
 *
 * **Members.** Equal names never make two members correspond. Each value of the input needs a counterpart in `members`,
 * unless `fallback` or `unknown: keep` covers the other values. An entry with `custom: true` is not checked, and
 * neither is a direction with a `converter`.
 *
 * **Enum mappings.** A mapping is an enum mapping when one side is an enum of the contract or a string schema with
 * `enum`. This applies to the property at the end of a key or `source` path, and to properties mapped by name alone.
 *
 * **Open sides.** An extensible enum, a contract `string` and a string schema without `enum` can hold other values.
 *
 * **Unions.** The discriminator of a variant is a constant, so it is never an enum here. [MappingUnionChecks] checks
 * the discriminator values of a union (M3.10).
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
    private val sourceConstants = entry.sourceConstants
    private val targetConstants = entry.targetConstants

    /**
     * The enum mapping of the target property [name].
     *
     * @property input the values of the source, whatever the direction
     * @property output the values of the target, whatever the direction
     * @property at the place in the contract where a finding is reported
     */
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
     * @property mapped the input values that have a counterpart in `members`
     * @property fallback the member that all other input values become, or null when there is none
     * @property remedies the ways to declare what the other values become, as text for a finding
     */
    private class Direction(
        val input: MappingMembers,
        val output: MappingMembers,
        val mapped: Set<String>,
        val fallback: String?,
        val remedies: String,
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
     * Returns whether [entry] maps an enum by its `members` in at least one direction (M2.4).
     *
     * An entry with `custom: true` or a `source` per form does not. Neither does an entry with a converter for every
     * direction that the mapping declares.
     */
    private fun byMembers(entry: MappingProperty): Boolean {
        val custom = entry.custom || entry.source is MappingSourcePath.Forms
        val unconverted = towardTarget(entry) || towardSource(entry)
        return !custom && unconverted
    }

    /** Returns whether the mapping goes toward the target and [entry] has no converter for that direction. */
    private fun towardTarget(entry: MappingProperty): Boolean =
        mapping.direction != ContractValues.TO_SOURCE && entry.converter?.toTarget == null

    /** Returns whether the mapping goes toward the source and [entry] has no converter for that direction. */
    private fun towardSource(entry: MappingProperty): Boolean =
        mapping.direction != ContractValues.TO_TARGET && entry.converter?.toSource == null

    /** Returns the enum mapping at the target path [name], or null when no enum is mapped there. */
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

    /** Returns whether either path is the discriminator of a variant, which is a constant and not an enum (K2.8). */
    private fun constant(
        name: String,
        sourceName: String,
    ): Boolean = sourceName in sourceConstants || name in targetConstants

    /** Returns the pointer to the key [name], or to the whole mapping when [name] has no key. */
    private fun entryAt(name: String): Pointer =
        if (name in mapping.properties) {
            at / ContractKeys.PROPERTIES / name
        } else {
            at
        }

    /**
     * Returns whether the target path [name] is mapped from the source path [sourceName].
     *
     * Both paths must start with a property of their side, and neither may be ignored. A shape only has the properties
     * it selects, not every property of its source.
     */
    private fun mapped(
        name: String,
        sourceName: String,
    ): Boolean {
        val named = sourceName.substringBefore('.') in source.names && name.substringBefore('.') in target.names
        return named && listOf(name, sourceName).none { it in mapping.ignore }
    }

    /**
     * Checks one enum mapping (M3.5).
     *
     * The names are always checked. Each declared direction is checked when it has no converter. When both directions
     * are checked, the extra rules for a `both` mapping apply too.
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
                    remedies = remedies(checked.output, toSource = false),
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
                    remedies = remedies(checked.input, toSource = true),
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
     * Returns the ways to declare what the other values of an open input become, as text for a finding.
     *
     * `unknown: keep` only works toward an open [output]. In a `both` mapping, `fallback` only applies toward the
     * target. Between two open sides of such a mapping, only `unknown: keep` is suggested, because the direction toward
     * the source needs it anyway.
     *
     * @param toSource whether the direction is toward the source
     */
    private fun remedies(
        output: MappingMembers,
        toSource: Boolean,
    ): String =
        when {
            !both -> if (output.closed) FALLBACK else "$FALLBACK, or $KEEP"
            !output.closed -> KEEP
            toSource -> "converter.toSource, as fallback applies toward the target only"
            else -> FALLBACK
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

    /** Checks one direction of an enum mapping, so that it is clear what each input value becomes. */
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

    /** Checks that an open input declares what its other values become, with `fallback` or `unknown: keep`. */
    private fun others(
        checked: EnumEntry,
        direction: Direction,
    ) {
        val undeclared = direction.fallback == null && !checked.entry.keepsUnknown
        if (!direction.input.closed && undeclared) {
            error(
                message =
                    "'${checked.name}' reads the open ${direction.input.label}, so it declares what other values " +
                        "become: ${direction.remedies}",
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

    /**
     * Checks that no two members of a `both` mapping share a counterpart.
     *
     * [check] only calls this when neither direction has a converter.
     */
    private fun oneToOne(checked: EnumEntry) {
        val members = checked.entry.members
        if (members.values.toSet().size != members.size) {
            error(
                message = "The members of '${checked.name}' are not one-to-one, as a both mapping needs",
                pointer = checked.at / ContractKeys.MEMBERS,
            )
        }
    }

    /**
     * Checks that a `both` mapping does not map a closed source onto an open target.
     *
     * The target could then hold a value without a counterpart in the source. [check] only calls this when neither
     * direction has a converter.
     */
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
        const val KEEP = "$UNKNOWN: keep"
    }
}
