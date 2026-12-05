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
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.Pointer

/**
 * The discriminator values of a union mapping (M3.10, `RIALTO-P050`): `variants` maps each discriminator value of
 * the source onto one of the target; equal values do not correspond.
 */
internal class UnionMappingChecks(
    private val context: CheckContext,
    private val mapping: Mapping,
    private val source: MappingSide,
    private val target: MappingSide,
    private val at: Pointer,
) {
    fun run() {
        val union = (source as? MappingSide.Internal)?.union != null || (target as? MappingSide.Internal)?.union != null
        if (!union) {
            return
        }

        if (mapping.variants.isEmpty()) {
            error(
                message =
                    "A union mapping declares variants, from each discriminator value of the source to one of " +
                        "the target; equal values do not correspond",
                pointer = at,
            )
            return
        }

        val sourceValues = discriminatorValues(source)
        sourceValues.orEmpty().filter { it !in mapping.variants }.forEach { value ->
            error(
                message = "Discriminator value '$value' of ${source.reference} has no counterpart in variants",
                pointer = at / Keys.VARIANTS,
            )
        }

        declared(sourceValues, discriminatorValues(target))
    }

    private fun error(
        message: String,
        pointer: Pointer,
    ) = context.error(Code.VALUE_MAPPING, message, pointer.text, requirement = "M3.10")

    /** Each key and value of `variants` is a discriminator value of its side, when the side declares them. */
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

    /** The discriminator values of a union side, or null when the side does not declare them. */
    private fun discriminatorValues(side: MappingSide): Set<String>? =
        when (side) {
            is MappingSide.Internal -> side.union?.variants?.keys
            is MappingSide.External -> side.schema.discriminatorValues()
        }
}
