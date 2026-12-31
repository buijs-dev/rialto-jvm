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
import dev.buijs.rialto.core.model.api.MappingDirection
import dev.buijs.rialto.core.model.api.TypeExpression
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks the presence flags of one mapping entry (M3.11, `RIALTO-P039`).
 *
 * A presence flag tells whether a property was present in the input. For example: `scoreSet: {presence: score}`.
 *
 * The following rules apply:
 * - The mapping goes toward the target, so its direction is not `toSource`.
 * - The flag is a non-nullable `boolean` property of the target.
 * - The flag reads a property of the source.
 * - The source tells an absent property apart from null ([MappingSide.keepsPresence]).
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

        if (mapping.direction == MappingDirection.TO_SOURCE) {
            reportError(
                message = "A presence flag is made toward the target, but this mapping is toSource",
                pointer = at / ContractKeys.DIRECTION,
            )
            return
        }

        for ((name, property) in flags) {
            val flagPointer = at / ContractKeys.PROPERTIES / name
            if (name !in target.names) {
                reportError(
                    message = "Presence flag '$name' is not a property of the target ${target.reference}",
                    pointer = flagPointer,
                )
            } else if (!isNonNullableBoolean(name)) {
                reportError(
                    message = "Presence flag '$name' is not a non-nullable boolean of ${target.reference}",
                    pointer = flagPointer,
                )
            }

            if (property.presence !in source.names) {
                reportError(
                    message =
                        "'${property.presence}' (presence of '$name') is not a property of the source " +
                            source.reference,
                    pointer = flagPointer / ContractKeys.PRESENCE,
                )
            }
        }

        if (!source.keepsPresence) {
            reportError(
                message = "The source ${source.reference} of a presence flag does not keep presence",
                pointer = at / ContractKeys.SOURCE,
                hint = "Read the flag from an external schema or a partial shape (D4.5)",
            )
        }
    }

    private fun reportError(
        message: String,
        pointer: Pointer,
        hint: String? = null,
    ) = context.error(Code.PRESENCE, message, pointer.text, hint, "M3.11")

    /**
     * Returns whether the target property [name] is a non-nullable `boolean`.
     *
     * For a union, only an identity property that all entity variants share can be a flag. The discriminator, or a
     * property of a single variant, cannot.
     */
    private fun isNonNullableBoolean(name: String): Boolean =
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
