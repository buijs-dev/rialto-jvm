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
 * `variants` maps discriminator values of the source onto those of the target; equal values do not correspond by
 * themselves. In each direction the mapping declares, each value of the side the values come from has a counterpart,
 * and toward the source that counterpart is unique. Each key and value of `variants` must be a discriminator value of
 * its side, when that side declares them. Each pair of variants that `variants` relates has a mapping of its own in
 * each direction the mapping declares (M4.1), also a variant without properties.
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
     * Returns whether the mapping needs `variants`: one side is a union of the contract, or both are union schemas.
     *
     * One union schema alone is not enough: its other side may be a type that holds what the variants have in common.
     */
    private fun betweenUnions(): Boolean {
        val sides = listOf(source, target)
        val schemas = sides.filterIsInstance<MappingSide.External>()
        return sides.any { it is MappingSide.Internal && it.union != null } ||
            schemas.count { it.schema.union } == sides.size
    }

    /** Checks that each of the [values] of [side], the side the values come from, is among the [mapped] ones. */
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

    /** Checks that, toward the source, each value of the target maps back to a single value of the source. */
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

    /** Checks that each key and value of `variants` is a discriminator value of its side, if the side declares them. */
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

    /** Checks that each pair of variants in `variants` has a mapping of its own in each direction declared (M4.1). */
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

    /** Checks that the [variant] of the value [from] and its [counterpart] map, in each direction declared (M4.1). */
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
     * Returns the variant of the discriminator [value] of [side], whose discriminator values are [values]; null when it
     * has none.
     *
     * A value that [side] does not have is reported by [declared]; one that names no schema is reported here. A side
     * that is no union, of the contract, has no variants.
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

    /** Returns the discriminator values of a union side, or null when the side does not declare them. */
    private fun discriminatorValues(side: MappingSide): Set<String>? =
        when (side) {
            is MappingSide.Internal -> side.union?.variants?.keys
            is MappingSide.External -> side.schema.discriminatorValues()
        }
}
