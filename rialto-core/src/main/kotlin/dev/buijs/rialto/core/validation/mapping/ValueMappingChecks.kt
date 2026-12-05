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
import dev.buijs.rialto.core.model.SourcePath
import dev.buijs.rialto.core.model.Values
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/**
 * The values of one mapping entry that correspond only as declared (`RIALTO-P050`):
 * - the members of an enum mapped without `converter` or `custom` (M3.5), where a key or `source` path ends, also
 *   through a path key: never by equal name, each value of the input has a counterpart in `members`, or `fallback`
 *   or `unknown: keep` covers the rest. An enum of the contract or a string schema with `enum` makes it an enum
 *   mapping, also between two schemas; a contract `string` and a string schema without `enum` are open;
 * - the discriminator values of a union (M3.10), checked by [UnionMappingChecks].
 */
internal class ValueMappingChecks(
    private val context: CheckContext,
    private val mapping: Mapping,
    private val source: MappingSide,
    private val target: MappingSide,
    private val at: Pointer,
) {
    private val lookup = MemberLookup(ContractTypes(context.contract))
    private val both = mapping.direction == Values.BOTH

    /** The enum mapping of the property [name], found at [at]: from the values of [input] to those of [output]. */
    private class EnumEntry(
        val name: String,
        val entry: PropertyMapping,
        val input: Members,
        val output: Members,
        val at: Pointer,
    )

    /**
     * One direction of an enum mapping, from [input] to [output]: `members` gives the values in [mapped] a
     * counterpart, and [fallback] is what the others become.
     */
    private class Direction(
        val input: Members,
        val output: Members,
        val mapped: Set<String>,
        val fallback: String?,
    )

    fun run() {
        // Each key, and each target property mapped by its name alone.
        val keys = mapping.properties.keys + target.names.filter { it !in mapping.properties }
        keys.forEach { name ->
            val entry = mapping.properties[name] ?: PropertyMapping()
            if (byMembers(entry)) {
                enumAt(name, entry)?.let { check(it) }
            }
        }

        UnionMappingChecks(context, mapping, source, target, at).run()
    }

    private fun error(
        message: String,
        pointer: Pointer,
    ) = context.error(Code.VALUE_MAPPING, message, pointer.text, requirement = "M3.5")

    /** Whether [entry] maps an enum by its members: without `converter` or `custom`, and from one path. */
    private fun byMembers(entry: PropertyMapping): Boolean {
        val converted = entry.custom || entry.converter != null
        return !converted && entry.source !is SourcePath.Forms
    }

    /** The enum mapping at the key or path [name] of the target; null when it maps no enum there. */
    private fun enumAt(
        name: String,
        entry: PropertyMapping,
    ): EnumEntry? {
        val sourceName = entry.sourcePath ?: name
        if (!mapped(name, sourceName)) {
            return null
        }

        val input = lookup.of(source, sourceName) ?: return null
        val output = lookup.of(target, name) ?: return null
        return EnumEntry(name, entry, input, output, entryAt(name)).takeIf { listOf(input, output).any { it.enum } }
    }

    /** Where the entry of [name] is: at its key, or at the mapping when it is mapped by its name alone. */
    private fun entryAt(name: String): Pointer = if (name in mapping.properties) at / Keys.PROPERTIES / name else at

    /**
     * Whether the path [name] of the target is mapped from the path [sourceName] of the source. A side has only the
     * properties it names: a shape those it selects, not every property of its source.
     */
    private fun mapped(
        name: String,
        sourceName: String,
    ): Boolean {
        val named = sourceName.substringBefore('.') in source.names && name.substringBefore('.') in target.names
        return named && listOf(name, sourceName).none { it in mapping.ignore }
    }

    /** M3.5: the names, each direction the mapping declares, and what a both mapping needs. */
    private fun check(checked: EnumEntry) {
        val entry = checked.entry
        names(checked)
        if (mapping.direction != Values.TO_SOURCE) {
            val toTarget =
                Direction(
                    input = checked.input,
                    output = checked.output,
                    mapped = entry.members.keys,
                    fallback = entry.fallback,
                )
            direction(checked, toTarget)
        }

        if (mapping.direction != Values.TO_TARGET) {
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

        oneToOne(checked)
        closedOntoOpen(checked)
    }

    /** Each name in `members` and `fallback` is a member of its side. */
    private fun names(checked: EnumEntry) {
        val entry = checked.entry
        entry.members.forEach { (from, to) ->
            member(from, checked.input, checked.at / Keys.MEMBERS / from)
            member(to, checked.output, checked.at / Keys.MEMBERS / from)
        }

        // Toward the source only, the fallback is a member of the source.
        val fallbackSide = if (mapping.direction == Values.TO_SOURCE) checked.input else checked.output
        entry.fallback?.let { member(it, fallbackSide, checked.at / FALLBACK) }
    }

    /** [member] is a member of [side], when the members of the side are known. */
    private fun member(
        member: String,
        side: Members,
        pointer: Pointer,
    ) {
        if (side.known && member !in side.members) {
            error(message = "'$member' is not a member of the ${side.label}", pointer = pointer)
        }
    }

    /** One direction: every input value has a counterpart, or what the others become is declared. */
    private fun direction(
        checked: EnumEntry,
        direction: Direction,
    ) {
        counterparts(checked, direction)
        others(checked, direction)
        kept(checked, direction)
    }

    /** Every value of a closed input has a counterpart, or a fallback covers the rest. */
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

    /** What the other values of an open input become is declared: `fallback`, or `unknown: keep`. */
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

    /** A closed output keeps no unknown value. */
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

    /** The members of a both mapping are one-to-one. */
    private fun oneToOne(checked: EnumEntry) {
        val members = checked.entry.members
        val oneToOne = members.values.toSet().size == members.size
        if (both && !oneToOne) {
            error(
                message = "The members of '${checked.name}' are not one-to-one, as a both mapping needs",
                pointer = checked.at / Keys.MEMBERS,
            )
        }
    }

    /** A both mapping maps no closed side onto an open one. */
    private fun closedOntoOpen(checked: EnumEntry) {
        val closedOntoOpen = checked.input.closed && !checked.output.closed
        if (both && closedOntoOpen) {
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
