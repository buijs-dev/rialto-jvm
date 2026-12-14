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
import dev.buijs.rialto.core.model.Values
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks the discriminator values of a union mapping (M3.10, `RIALTO-P050`).
 *
 * `variants` maps discriminator values of the source onto those of the target; equal values do not correspond by
 * themselves. In each direction the mapping declares, each value of the side the values come from has a counterpart,
 * and toward the source that counterpart is unique. Each key and value of `variants` must be a discriminator value of
 * its side, when that side declares them.
 */
internal class UnionMappingChecks(
    private val context: CheckContext,
    private val mapping: Mapping,
    private val source: MappingSide,
    private val target: MappingSide,
    private val at: Pointer,
) {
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
        if (mapping.direction != Values.TO_SOURCE) {
            counterparts(source, sourceValues, mapping.variants.keys)
        }

        if (mapping.direction != Values.TO_TARGET) {
            counterparts(target, targetValues, mapping.variants.values.toSet())
            oneToOne()
        }

        declared(sourceValues, targetValues)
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
            pointer = at / Keys.VARIANTS,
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
                    pointer = at / Keys.VARIANTS / from,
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
                    pointer = at / Keys.VARIANTS / from,
                )
            }

            if (targetValues != null && to !in targetValues) {
                error(
                    message = "'$to' is not a discriminator value of ${target.reference}",
                    pointer = at / Keys.VARIANTS / from,
                )
            }
        }
    }

    /** Returns the discriminator values of a union side, or null when the side does not declare them. */
    private fun discriminatorValues(side: MappingSide): Set<String>? =
        when (side) {
            is MappingSide.Internal -> side.union?.variants?.keys
            is MappingSide.External -> side.schema.discriminatorValues()
        }
}
