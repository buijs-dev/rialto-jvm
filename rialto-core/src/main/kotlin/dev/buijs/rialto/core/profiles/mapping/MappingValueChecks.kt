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
 * `enum`. This applies to the property at the end of a key or `source` path.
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
     * @property source the values of the source side, whatever the direction
     * @property target the values of the target side, whatever the direction
     */
    private class EnumEntry(
        val pair: MappingPair,
        val source: MappingMembers,
        val target: MappingMembers,
    ) {
        val name: String get() = pair.name
        val property: MappingProperty get() = pair.property
        val at: Pointer get() = pair.pointer

        /** Whether the values go in both directions, with or without a converter. */
        val isBidirectional: Boolean get() = pair.flows.size == 2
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
        for (pair in pairs) {
            if (pair.unconverted.isEmpty()) {
                continue
            }

            val enumEntry = findEnumEntry(pair)
            if (enumEntry == null) {
                reportUnusedEnumKey(pair)
            } else {
                checkEnumEntry(enumEntry)
            }
        }
    }

    private fun reportError(
        requirement: String,
        message: String,
        pointer: Pointer,
    ) = context.error(Code.VALUE_MAPPING, message, pointer.text, requirement = requirement)

    /**
     * Returns the enum mapping of [pair], or null when no enum is mapped there.
     *
     * The enum is the property itself, or the content of a collection ([MappingMemberPlace]).
     */
    private fun findEnumEntry(pair: MappingPair): EnumEntry? =
        MappingMemberPlace.entries.firstNotNullOfOrNull { place ->
            val sourceMembers =
                lookup.of(pair.source, place)
                    ?: return@firstNotNullOfOrNull null

            val targetMembers =
                lookup.of(pair.target, place)
                    ?: return@firstNotNullOfOrNull null

            if (sourceMembers.enum || targetMembers.enum) {
                EnumEntry(pair, sourceMembers, targetMembers)
            } else {
                null
            }
        }

    /**
     * Checks that [pair], which is no enum mapping, declares no key that only does something for one.
     *
     * Nothing is reported when one side is an enum, because [MappingTypeChecks] then checks the other. Nor is it when a
     * property does not exist, which [MappingNameChecks] reports.
     */
    private fun reportUnusedEnumKey(pair: MappingPair) {
        val enumKey = pair.property.enumKey ?: return
        val ends = listOf(pair.source, pair.target)
        val allValues = ends.flatMap { end -> MappingMemberPlace.entries.mapNotNull { place -> lookup.of(end, place) } }
        if (allValues.none { it.enum } && ends.all(lookup::resolves)) {
            reportError(
                requirement = ENUM_KEYS,
                message = "'${pair.name}' declares $enumKey, but neither side is an enum, or a string schema with enum",
                pointer = pair.pointer / enumKey,
            )
        }
    }

    /**
     * Checks one enum mapping (M3.5).
     *
     * The names are always checked. Each declared direction is checked when it has no converter. When both directions
     * are checked, the extra rules for a `both` mapping apply too.
     */
    private fun checkEnumEntry(enumEntry: EnumEntry) {
        checkMemberNames(enumEntry)
        val unconvertedFlows = enumEntry.pair.unconverted
        for (flow in unconvertedFlows) {
            val direction =
                if (flow.direction == MappingDirection.TO_TARGET) {
                    towardTarget(enumEntry)
                } else {
                    towardSource(enumEntry)
                }

            checkDirection(enumEntry, direction)
        }

        // Only a both mapping goes both ways.
        // A converter in one direction undoes no members,
        // so they need not go back as they came.
        if (unconvertedFlows.size == 2) {
            checkOneToOne(enumEntry)
            checkClosedOntoOpen(enumEntry)
        }
    }

    private fun towardTarget(enumEntry: EnumEntry): Direction =
        Direction(
            input = enumEntry.source,
            output = enumEntry.target,
            mapped = enumEntry.property.members.keys,
            fallback = enumEntry.property.fallback,
            remedies = remedies(enumEntry.target, enumEntry.isBidirectional, toSource = false),
        )

    private fun towardSource(enumEntry: EnumEntry): Direction =
        Direction(
            input = enumEntry.target,
            output = enumEntry.source,
            mapped =
                enumEntry.property.members.values
                    .toSet(),
            // In a both mapping the fallback applies toward the target only.
            fallback = enumEntry.property.fallback.takeUnless { enumEntry.isBidirectional },
            remedies = remedies(enumEntry.source, enumEntry.isBidirectional, toSource = true),
        )

    /**
     * Returns the ways to declare what the other values of an open input become, as text for a finding.
     *
     * `unknown: keep` only works toward an open [output]. In a `both` mapping, `fallback` only applies toward the
     * target. Between two open sides of such a mapping, only `unknown: keep` is suggested, because the direction toward
     * the source needs it anyway.
     *
     * @param isBidirectional whether the mapping goes in both directions
     * @param toSource whether the direction is toward the source
     */
    private fun remedies(
        output: MappingMembers,
        isBidirectional: Boolean,
        toSource: Boolean,
    ): String =
        when {
            !isBidirectional -> if (output.closed) FALLBACK else "$FALLBACK, or $KEEP"
            !output.closed -> KEEP
            toSource -> "converter.toSource, as fallback applies toward the target only"
            else -> FALLBACK
        }

    /**
     * Checks that each name in `members` and `fallback` is a member of its side.
     *
     * The fallback is a member of the target, or of the source in a `toSource` mapping.
     */
    private fun checkMemberNames(enumEntry: EnumEntry) {
        val property = enumEntry.property
        for ((sourceMember, targetMember) in property.members) {
            val memberPointer = enumEntry.at / ContractKeys.MEMBERS / sourceMember
            checkMember(sourceMember, enumEntry.source, memberPointer)
            checkMember(targetMember, enumEntry.target, memberPointer)
        }

        // Toward the source only, the fallback is a member of the source.
        val firstFlow = enumEntry.pair.flows.first()
        val fallbackSide = if (firstFlow.direction == MappingDirection.TO_SOURCE) enumEntry.source else enumEntry.target
        property.fallback?.let { fallback ->
            checkMember(fallback, fallbackSide, enumEntry.at / ContractKeys.FALLBACK)
        }
    }

    /** Checks that [member] is a member of [side], when the members of the side are known. */
    private fun checkMember(
        member: String,
        side: MappingMembers,
        pointer: Pointer,
    ) {
        if (side.known && member !in side.members) {
            reportError(
                requirement = MEMBER_NAMES,
                message = "'$member' is not a member of the ${side.label}",
                pointer = pointer,
            )
        }
    }

    /** Checks one direction of an enum mapping, so that it is clear what each input value becomes. */
    private fun checkDirection(
        enumEntry: EnumEntry,
        direction: Direction,
    ) {
        checkMissingCounterparts(enumEntry, direction)
        checkOpenInputHandling(enumEntry, direction)
        checkUnknownKeep(enumEntry, direction)
    }

    /** Checks that every value of a closed input has a counterpart, or that a fallback covers the rest. */
    private fun checkMissingCounterparts(
        enumEntry: EnumEntry,
        direction: Direction,
    ) {
        val input = direction.input
        val missingMembers = input.members.filter { it !in direction.mapped }
        val hasUnmappedMembers = input.closed && missingMembers.isNotEmpty()
        if (hasUnmappedMembers && direction.fallback == null) {
            reportError(
                requirement = CLOSED_INPUT,
                message =
                    "'${enumEntry.name}' leaves $missingMembers of the ${input.label} without a counterpart; " +
                        "equal names do not correspond",
                pointer = enumEntry.at,
            )
        }
    }

    /** Checks that an open input declares what its other values become, with `fallback` or `unknown: keep`. */
    private fun checkOpenInputHandling(
        enumEntry: EnumEntry,
        direction: Direction,
    ) {
        val handlesOtherValues = direction.fallback != null || enumEntry.property.keepsUnknown
        if (!direction.input.closed && !handlesOtherValues) {
            reportError(
                requirement = OPEN_INPUT,
                message =
                    "'${enumEntry.name}' reads the open ${direction.input.label}, so it declares what other values " +
                        "become: ${direction.remedies}",
                pointer = enumEntry.at,
            )
        }
    }

    /** Checks that `unknown: keep` is not used toward a closed output. */
    private fun checkUnknownKeep(
        enumEntry: EnumEntry,
        direction: Direction,
    ) {
        if (enumEntry.property.keepsUnknown && direction.output.closed) {
            reportError(
                requirement = OPEN_INPUT,
                message = "'${enumEntry.name}' keeps unknown values, but the ${direction.output.label} is closed",
                pointer = enumEntry.at / ContractKeys.UNKNOWN,
            )
        }
    }

    /**
     * Checks that no two members of a `both` mapping share a counterpart.
     *
     * [checkEnumEntry] only calls this when neither direction has a converter.
     */
    private fun checkOneToOne(enumEntry: EnumEntry) {
        val members = enumEntry.property.members
        if (members.values.toSet().size != members.size) {
            reportError(
                requirement = BOTH_DIRECTIONS,
                message = "The members of '${enumEntry.name}' are not one-to-one, as a both mapping needs",
                pointer = enumEntry.at / ContractKeys.MEMBERS,
            )
        }
    }

    /**
     * Checks that a `both` mapping does not map a closed source onto an open target.
     *
     * The target could then hold a value without a counterpart in the source. [checkEnumEntry] only calls this when
     * neither direction has a converter.
     */
    private fun checkClosedOntoOpen(enumEntry: EnumEntry) {
        if (enumEntry.source.closed && !enumEntry.target.closed) {
            reportError(
                requirement = BOTH_DIRECTIONS,
                message =
                    "'${enumEntry.name}' maps the closed ${enumEntry.source.label} onto the open " +
                        "${enumEntry.target.label} in a both mapping: a value the target adds has no counterpart " +
                        "in the source",
                pointer = enumEntry.at,
            )
        }
    }

    private companion object {
        const val CLOSED_INPUT = "M3.5b"
        const val OPEN_INPUT = "M3.5c"
        const val MEMBER_NAMES = "M3.5d"
        const val ENUM_KEYS = "M3.5e"
        const val BOTH_DIRECTIONS = "M3.5f"
        const val FALLBACK = ContractKeys.FALLBACK
        const val KEEP = "${ContractKeys.UNKNOWN}: ${ContractValues.KEEP}"
    }
}
