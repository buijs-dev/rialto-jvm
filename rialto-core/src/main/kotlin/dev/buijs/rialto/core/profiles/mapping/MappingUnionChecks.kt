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
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks the discriminator values of a union mapping (M3.10, `RIALTO-P050`).
 *
 * The `variants` of the entry map each discriminator value of the source onto one of the target. Equal values do not
 * correspond by themselves.
 *
 * The following rules apply, in each direction that the mapping declares:
 * - Each discriminator value of the input has a counterpart in `variants`.
 * - Toward the source, no two source values share the same target value.
 * - Each key and value of `variants` is a discriminator value of its side, if that side declares its values.
 * - Each pair of variants has a mapping of its own, even when a variant has no properties (M4.1).
 */
internal class MappingUnionChecks(
    private val context: CheckContext,
    entry: MappingEntry,
    private val own: MappingOwnEntries,
) {
    private val mapping = entry.mapping
    private val source = entry.source
    private val target = entry.target
    private val at = entry.at

    fun run() {
        if (mapping.variants.isEmpty()) {
            if (!betweenUnions()) {
                return
            }

            error(
                message =
                    "A union mapping declares variants, from each discriminator value of the source to one of " +
                        "the target; equal values do not correspond",
                pointer = at,
            )
            return
        }

        val sourceValues = discriminatorValues(source)
        val targetValues = discriminatorValues(target)
        if (mapping.direction != ContractValues.TO_SOURCE) {
            counterparts(source, sourceValues, mapping.variants.keys)
        }

        if (mapping.direction != ContractValues.TO_TARGET) {
            counterparts(target, targetValues, mapping.variants.values.toSet())
            oneToOne()
        }

        declared(sourceValues, targetValues)
        ownMappings(sourceValues, targetValues)
    }

    /**
     * Returns whether the mapping needs `variants`.
     *
     * It does when one side is a union of the contract, or when both sides are union schemas. A single union schema is
     * not enough, because the other side may be a type with only the shared properties of the variants.
     */
    private fun betweenUnions(): Boolean {
        val sides = listOf(source, target)
        val schemas = sides.filterIsInstance<MappingSide.External>()
        return sides.any { it is MappingSide.Internal && it.union != null } ||
            schemas.count { it.schema.union } == sides.size
    }

    /** Checks that each of the [values] of the input [side] occurs in [mapped]. */
    private fun counterparts(
        side: MappingSide,
        values: Set<String>?,
        mapped: Set<String>,
    ) = values.orEmpty().filter { it !in mapped }.forEach { value ->
        error(
            message = "Discriminator value '$value' of ${side.reference} has no counterpart in variants",
            pointer = at / ContractKeys.VARIANTS,
        )
    }

    /**
     * Checks that no two source values map onto the same target value.
     *
     * Toward the source, a target value must lead back to a single source value.
     */
    private fun oneToOne() {
        val seen = mutableMapOf<String, String>()
        mapping.variants.forEach { (from, to) ->
            val other = seen.putIfAbsent(to, from)
            if (other != null) {
                error(
                    message = "'$from' and '$other' both map onto '$to', which has one counterpart toward the source",
                    pointer = at / ContractKeys.VARIANTS / from,
                )
            }
        }
    }

    private fun error(
        message: String,
        pointer: Pointer,
    ) = context.error(Code.VALUE_MAPPING, message, pointer.text, requirement = "M3.10")

    /**
     * Checks that each key and value of `variants` is a discriminator value of its side.
     *
     * A side whose values are null does not declare them and is not checked.
     */
    private fun declared(
        sourceValues: Set<String>?,
        targetValues: Set<String>?,
    ) {
        mapping.variants.forEach { (from, to) ->
            if (sourceValues != null && from !in sourceValues) {
                error(
                    message = "'$from' is not a discriminator value of ${source.reference}",
                    pointer = at / ContractKeys.VARIANTS / from,
                )
            }

            if (targetValues != null && to !in targetValues) {
                error(
                    message = "'$to' is not a discriminator value of ${target.reference}",
                    pointer = at / ContractKeys.VARIANTS / from,
                )
            }
        }
    }

    /** Checks that each pair of variants has a mapping of its own in each declared direction (M4.1). */
    private fun ownMappings(
        sourceValues: Set<String>?,
        targetValues: Set<String>?,
    ) {
        mapping.variants.forEach { (from, to) ->
            val variant = variant(source, from, sourceValues)
            val counterpart = variant(target, to, targetValues)
            if (variant != null && counterpart != null) {
                ownMapping(from, variant, counterpart)
            }
        }
    }

    /**
     * Checks that entries map [variant] and [counterpart] onto each other in each declared direction (M4.1).
     *
     * @param from the discriminator value of [variant], where a finding is reported
     */
    private fun ownMapping(
        from: String,
        variant: MappingOwnEntries.End,
        counterpart: MappingOwnEntries.End,
    ) {
        if (mapping.direction != ContractValues.TO_SOURCE && !own.maps(variant, counterpart)) {
            missing(from, variant, counterpart)
        }

        if (mapping.direction != ContractValues.TO_TARGET && !own.maps(counterpart, variant)) {
            missing(from, counterpart, variant)
        }
    }

    private fun missing(
        from: String,
        input: MappingOwnEntries.End,
        output: MappingOwnEntries.End,
    ) = error(
        message = "No mapping maps the variant $input toward $output, as the variants of '$from' need (M4.1)",
        pointer = at / ContractKeys.VARIANTS / from,
    )

    /**
     * Returns the variant that the discriminator [value] stands for on [side], or null when there is none.
     *
     * A contract side that is not a union has no variants. In a schema, a value that names no schema is reported here.
     * A value that is missing from [values] is not, because [declared] reports it.
     *
     * @param values the discriminator values of [side], or null when it does not declare them
     */
    private fun variant(
        side: MappingSide,
        value: String,
        values: Set<String>?,
    ): MappingOwnEntries.End? =
        when (side) {
            is MappingSide.Internal -> {
                side.union
                    ?.variants
                    ?.get(value)
                    ?.let(MappingOwnEntries.End::Contract)
            }
            is MappingSide.External -> {
                val variant = side.schema.variant(value)
                val undeclared = values != null && value !in values
                if (variant == null && !undeclared) {
                    error(
                        message =
                            "Discriminator value '$value' of ${side.reference} names no schema: neither through its " +
                                "discriminator.mapping nor as a schema of components/schemas",
                        pointer = at / ContractKeys.VARIANTS,
                    )
                }

                variant?.let { MappingOwnEntries.schema(side, it) }
            }
        }

    /** Returns the discriminator values of [side], or null when it does not declare them. */
    private fun discriminatorValues(side: MappingSide): Set<String>? =
        when (side) {
            is MappingSide.Internal -> side.union?.variants?.keys
            is MappingSide.External -> side.schema.discriminatorValues()
        }
}
