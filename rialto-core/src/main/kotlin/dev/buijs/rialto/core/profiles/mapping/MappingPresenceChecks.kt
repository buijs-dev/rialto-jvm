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
import dev.buijs.rialto.core.api.model.TypeExpression
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks the presence flags of one mapping entry (M3.11, `RIALTO-P039`).
 *
 * A flag is made toward the target, so the entry may not be `toSource`. Each flag is a non-nullable `boolean`
 * property of the target and reads a property of the source, and that source keeps presence: an external schema or
 * a partial shape.
 */
internal class MappingPresenceChecks(
    private val context: CheckContext,
    entry: MappingEntry,
) {
    private val mapping = entry.mapping
    private val source = entry.source
    private val target = entry.target
    private val at = entry.at

    fun run() {
        val flags = mapping.properties.filterValues { it.presence != null }
        if (flags.isEmpty()) {
            return
        }

        if (mapping.direction == ContractValues.TO_SOURCE) {
            error(
                message = "A presence flag is made toward the target, but this mapping is toSource",
                pointer = at / ContractKeys.DIRECTION,
            )
            return
        }

        flags.forEach { (name, entry) ->
            val flagAt = at / ContractKeys.PROPERTIES / name
            if (name !in target.names) {
                error(
                    message = "Presence flag '$name' is not a property of the target ${target.reference}",
                    pointer = flagAt,
                )
            } else if (!flag(name)) {
                error(
                    message = "Presence flag '$name' is not a non-nullable boolean of ${target.reference}",
                    pointer = flagAt,
                )
            }

            if (entry.presence !in source.names) {
                error(
                    message =
                        "'${entry.presence}' (presence of '$name') is not a property of the source " +
                            source.reference,
                    pointer = flagAt / ContractKeys.PRESENCE,
                )
            }
        }

        if (!source.keepsPresence) {
            error(
                message = "The source ${source.reference} of a presence flag does not keep presence",
                pointer = at / ContractKeys.SOURCE,
                hint = "Read the flag from an external schema or a partial shape (D4.5)",
            )
        }
    }

    private fun error(
        message: String,
        pointer: Pointer,
        hint: String? = null,
    ) = context.error(Code.PRESENCE, message, pointer.text, hint, "M3.11")

    /**
     * Returns whether the target property [name] is a non-nullable `boolean`.
     *
     * A union only has the properties its variants share as its own, so a property of one variant, or the
     * discriminator, is not a flag of the union.
     */
    private fun flag(name: String): Boolean =
        when (target) {
            is MappingSide.Internal -> {
                val property = target.properties[name] ?: return false
                property.type == TypeExpression.Scalar.BOOLEAN && !property.nullable
            }
            is MappingSide.External -> {
                val schema = target.schema.properties.getValue(name)
                schema.types == setOf(JSON_BOOLEAN) && !schema.nullable
            }
        }

    private companion object {
        /** The JSON Schema type of a boolean. */
        const val JSON_BOOLEAN = "boolean"
    }
}
