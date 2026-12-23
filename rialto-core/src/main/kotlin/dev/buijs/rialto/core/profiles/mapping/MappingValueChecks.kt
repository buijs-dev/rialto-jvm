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
import dev.buijs.rialto.core.model.ContractValues
import dev.buijs.rialto.core.model.api.MappingDirection
import dev.buijs.rialto.core.model.api.MappingProperty
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks which enum members correspond in one mapping entry (M3.5, `RIALTO-P050`).
 *
 * **Pairs.** The pairs are those of [MappingPair]. Only a direction without a `converter` is checked.
 *
 * **Members.** Equal names never make two members correspond. Each value of the input needs a counterpart in `members`,
 * unless `fallback` or `unknown: keep` covers the other values. These keys do nothing for a pair without an enum, so there
 * they are an error.
 *
 * **Enum mappings.** A mapping is an enum mapping when one side is an enum of the contract or a string schema with
 * `enum`. This applies to the property at the end of a key or `source` path, and to properties mapped by name alone.
 *
 * **Collections.** The rules also hold for the elements of a list or set, and for the values of a map. The `members` of
 * the entry then relate those elements or values. The keys of a map are not checked.
 *
 * **Open sides.** An extensible enum, a contract `string` and a string schema without `enum` can hold other values.
 *
 * **Unions.** The discriminator of a variant is a constant, so it is never an enum here. [MappingUnionChecks] checks
 * the discriminator values of a union (M3.10).
 */
internal class MappingValueChecks(
    private val context: CheckContext,
    private val pairs: List<MappingPair>,
) {
    private val lookup = MappingMemberLookup(ContractTypes(context.contract))

    /**
     * The enum mapping of one [pair].
     *
     * @property input the values of the source, whatever the direction
     * @property output the values of the target, whatever the direction
     */
    private class EnumEntry(
        val pair: MappingPair,
        val input: MappingMembers,
        val output: MappingMembers,
    ) {
        val name: String get() = pair.name
        val entry: MappingProperty get() = pair.property
        val at: Pointer get() = pair.pointer

        /** Whether the values go in both directions, with or without a converter. */
        val both: Boolean get() = pair.flows.size == 2
    }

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
        pairs.filter { it.unconverted.isNotEmpty() }.forEach { pair ->
            val checked = enumAt(pair)
            if (checked == null) {
                unused(pair)
            } else {
                check(checked)
            }
        }
    }

    private fun error(
        message: String,
        pointer: Pointer,
    ) = context.error(Code.VALUE_MAPPING, message, pointer.text, requirement = "M3.5")

    /**
     * Returns the enum mapping of [pair], or null when no enum is mapped there.
     *
     * The enum is the property itself, or the content of a collection ([MappingMemberPlace]).
     */
    private fun enumAt(pair: MappingPair): EnumEntry? =
        MappingMemberPlace.entries.firstNotNullOfOrNull { place ->
            val input = lookup.of(pair.source, place) ?: return@firstNotNullOfOrNull null
            val output = lookup.of(pair.target, place) ?: return@firstNotNullOfOrNull null
            EnumEntry(pair, input, output).takeIf { listOf(input, output).any { it.enum } }
        }

    /**
     * Checks that [pair], which is no enum mapping, declares no key that only does something for one.
     *
     * Nothing is reported when one side is an enum, because [MappingTypeChecks] then checks the other. Nor is it when a
     * property does not exist, which [MappingNameChecks] reports.
     */
    private fun unused(pair: MappingPair) {
        val key = pair.property.enumKey ?: return
        val ends = listOf(pair.source, pair.target)
        val values = ends.flatMap { end -> MappingMemberPlace.entries.mapNotNull { place -> lookup.of(end, place) } }
        if (values.none { it.enum } && ends.all(lookup::resolves)) {
            error(
                message = "'${pair.name}' declares $key, but neither side is an enum, or a string schema with enum",
                pointer = pair.pointer / key,
            )
        }
    }

    /**
     * Checks one enum mapping (M3.5).
     *
     * The names are always checked. Each declared direction is checked when it has no converter. When both directions
     * are checked, the extra rules for a `both` mapping apply too.
     */
    private fun check(checked: EnumEntry) {
        names(checked)
        val unconverted = checked.pair.unconverted
        unconverted.forEach { flow ->
            val toTarget = flow.direction == MappingDirection.TO_TARGET
            direction(checked, if (toTarget) towardTarget(checked) else towardSource(checked))
        }

        // Only a both mapping goes both ways. A converter in one direction undoes no members, so they need not go back
        // as they came.
        if (unconverted.size == 2) {
            oneToOne(checked)
            closedOntoOpen(checked)
        }
    }

    private fun towardTarget(checked: EnumEntry): Direction =
        Direction(
            input = checked.input,
            output = checked.output,
            mapped = checked.entry.members.keys,
            fallback = checked.entry.fallback,
            remedies = remedies(checked.output, checked.both, toSource = false),
        )

    private fun towardSource(checked: EnumEntry): Direction =
        Direction(
            input = checked.output,
            output = checked.input,
            mapped =
                checked.entry.members.values
                    .toSet(),
            // In a both mapping the fallback applies toward the target only.
            fallback = checked.entry.fallback.takeUnless { checked.both },
            remedies = remedies(checked.input, checked.both, toSource = true),
        )

    /**
     * Returns the ways to declare what the other values of an open input become, as text for a finding.
     *
     * `unknown: keep` only works toward an open [output]. In a `both` mapping, `fallback` only applies toward the
     * target. Between two open sides of such a mapping, only `unknown: keep` is suggested, because the direction toward
     * the source needs it anyway.
     *
     * @param both whether the mapping goes in both directions
     * @param toSource whether the direction is toward the source
     */
    private fun remedies(
        output: MappingMembers,
        both: Boolean,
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
        val first = checked.pair.flows.first()
        val fallbackSide = if (first.direction == MappingDirection.TO_SOURCE) checked.input else checked.output
        entry.fallback?.let { member(it, fallbackSide, checked.at / ContractKeys.FALLBACK) }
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
                pointer = checked.at / ContractKeys.UNKNOWN,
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
        const val FALLBACK = ContractKeys.FALLBACK
        const val KEEP = "${ContractKeys.UNKNOWN}: ${ContractValues.KEEP}"
    }
}
