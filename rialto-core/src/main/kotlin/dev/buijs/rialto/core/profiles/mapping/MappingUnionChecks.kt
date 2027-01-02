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
    private val entry: MappingEntry,
    private val own: MappingOwnEntries,
) {
    private val mapping = entry.mapping
    private val source = entry.source
    private val target = entry.target
    private val at = entry.at

    fun run() {
        if (mapping.variants.isEmpty()) {
            if (!entry.betweenUnions) {
                return
            }

            reportError(
                message =
                    "A union mapping declares variants, from each discriminator value of the source to one of " +
                        "the target; equal values do not correspond",
                pointer = at,
            )
            return
        }

        val sourceValues = discriminatorValues(source)
        val targetValues = discriminatorValues(target)
        if (mapping.direction.towardTarget) {
            checkMissingCounterparts(source, sourceValues, mapping.variants.keys)
        }

        if (mapping.direction.towardSource) {
            checkMissingCounterparts(target, targetValues, mapping.variants.values.toSet())
            checkOneToOne()
        }

        checkDeclaredValues(sourceValues, targetValues)
        checkVariantMappings(sourceValues, targetValues)
    }

    /** Checks that each of the [declaredValues] of the input [side] occurs in [mappedValues]. */
    private fun checkMissingCounterparts(
        side: MappingSide,
        declaredValues: Set<String>?,
        mappedValues: Set<String>,
    ) {
        val unmappedValues = declaredValues.orEmpty().filter { it !in mappedValues }
        for (value in unmappedValues) {
            reportError(
                message = "Discriminator value '$value' of ${side.reference} has no counterpart in variants",
                pointer = at / ContractKeys.VARIANTS,
            )
        }
    }

    /**
     * Checks that no two source values map onto the same target value.
     *
     * Toward the source, a target value must lead back to a single source value.
     */
    private fun checkOneToOne() {
        val sourceByTarget = mutableMapOf<String, String>()
        for ((sourceValue, targetValue) in mapping.variants) {
            val previousSource = sourceByTarget.putIfAbsent(targetValue, sourceValue)
            if (previousSource != null) {
                reportError(
                    message =
                        "'$sourceValue' and '$previousSource' both map onto '$targetValue', " +
                            "which has one counterpart toward the source",
                    pointer = at / ContractKeys.VARIANTS / sourceValue,
                )
            }
        }
    }

    private fun reportError(
        message: String,
        pointer: Pointer,
    ) = context.error(Code.VALUE_MAPPING, message, pointer.text, requirement = "M3.10")

    /**
     * Checks that each key and value of `variants` is a discriminator value of its side.
     *
     * A side whose values are null does not declare them and is not checked.
     */
    private fun checkDeclaredValues(
        sourceValues: Set<String>?,
        targetValues: Set<String>?,
    ) {
        for ((sourceValue, targetValue) in mapping.variants) {
            if (sourceValues != null && sourceValue !in sourceValues) {
                reportError(
                    message = "'$sourceValue' is not a discriminator value of ${source.reference}",
                    pointer = at / ContractKeys.VARIANTS / sourceValue,
                )
            }

            if (targetValues != null && targetValue !in targetValues) {
                reportError(
                    message = "'$targetValue' is not a discriminator value of ${target.reference}",
                    pointer = at / ContractKeys.VARIANTS / sourceValue,
                )
            }
        }
    }

    /** Checks that each pair of variants has a mapping of its own in each declared direction (M4.1). */
    private fun checkVariantMappings(
        sourceValues: Set<String>?,
        targetValues: Set<String>?,
    ) {
        for ((sourceValue, targetValue) in mapping.variants) {
            val sourceVariant = resolveVariantOrReport(source, sourceValue, sourceValues)
            val targetVariant = resolveVariantOrReport(target, targetValue, targetValues)
            if (sourceVariant != null && targetVariant != null) {
                checkVariantMapping(sourceValue, sourceVariant, targetVariant)
            }
        }
    }

    /**
     * Checks that entries map [sourceVariant] and [targetVariant] onto each other in each declared direction (M4.1).
     *
     * @param sourceValue the discriminator value of [sourceVariant], where a finding is reported
     */
    private fun checkVariantMapping(
        sourceValue: String,
        sourceVariant: MappingOwnEntries.End,
        targetVariant: MappingOwnEntries.End,
    ) {
        if (mapping.direction.towardTarget && !own.maps(sourceVariant, targetVariant)) {
            reportMissingVariantMapping(sourceValue, sourceVariant, targetVariant)
        }

        if (mapping.direction.towardSource && !own.maps(targetVariant, sourceVariant)) {
            reportMissingVariantMapping(sourceValue, targetVariant, sourceVariant)
        }
    }

    private fun reportMissingVariantMapping(
        sourceValue: String,
        input: MappingOwnEntries.End,
        output: MappingOwnEntries.End,
    ) = reportError(
        message = "No mapping maps the variant $input toward $output, as the variants of '$sourceValue' need (M4.1)",
        pointer = at / ContractKeys.VARIANTS / sourceValue,
    )

    /**
     * Returns the variant that the discriminator [value] stands for on [side], or null when there is none.
     *
     * A contract side that is not a union has no variants. In a schema, a value that names no schema is reported here.
     * A value that is missing from [declaredValues] is not, because [checkDeclaredValues] reports it.
     *
     * @param declaredValues the discriminator values of [side], or null when it does not declare them
     */
    private fun resolveVariantOrReport(
        side: MappingSide,
        value: String,
        declaredValues: Set<String>?,
    ): MappingOwnEntries.End? =
        when (side) {
            is MappingSide.Internal -> {
                side.union
                    ?.variants
                    ?.get(value)
                    ?.let(MappingOwnEntries.End::Contract)
            }
            is MappingSide.External -> {
                val variantSchema = side.schema.variant(value)
                val isDeclared = declaredValues == null || value in declaredValues
                if (variantSchema == null && isDeclared) {
                    reportError(
                        message =
                            "Discriminator value '$value' of ${side.reference} names no schema: neither through its " +
                                "discriminator.mapping nor as a schema of components/schemas",
                        pointer = at / ContractKeys.VARIANTS,
                    )
                }

                variantSchema?.let { MappingOwnEntries.schema(side.reference.substringBefore('#'), it) }
            }
        }

    /** Returns the discriminator values of [side], or null when it does not declare them. */
    private fun discriminatorValues(side: MappingSide): Set<String>? =
        when (side) {
            is MappingSide.Internal -> side.union?.variants?.keys
            is MappingSide.External -> side.schema.discriminatorValues()
        }
}
