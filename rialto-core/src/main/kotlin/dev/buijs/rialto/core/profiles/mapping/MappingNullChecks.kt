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
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks that a mapping entry never sends null to a property that does not admit it (M3.12, `RIALTO-P051`).
 *
 * The pairs are those of [MappingPair], and each direction that the entry declares is checked separately. A direction
 * is skipped when its converter receives null (`nulls: pass`), because the converter then decides what null becomes.
 *
 * A pair is not checked when it is unknown whether a side admits null. For example: a property that the schema does not
 * declare.
 */
internal class MappingNullChecks(
    private val context: CheckContext,
    private val pairs: List<MappingPair>,
) {
    private val types = ContractTypes(context.contract)

    fun run() {
        pairs.forEach { pair ->
            pair.flows
                .filterNot { it.converterHandlesNull }
                .filter { canBeNull(it.input) && !acceptsNull(it.output) }
                .forEach { report(it, pair.pointer) }
        }
    }

    private fun report(
        flow: MappingValueFlow,
        pointer: Pointer,
    ) {
        val input = flow.input
        val output = flow.output
        context.error(
            code = Code.NULL_MAPPING,
            message =
                "'${output.path}' of ${output.side.reference} does not admit null, but '${input.path}' of " +
                    "${input.side.reference} does (${flow.direction.label})",
            pointer = pointer.text,
            hint =
                "Make both admit null, or neither; or let a converter with nulls: pass, or custom: true, " +
                    "decide what null becomes",
            requirement = "M3.12",
        )
    }

    /**
     * Returns whether the input [end] can be null (M2.8).
     *
     * This is so when the property itself admits null, or a property on the path to it. The result is false for a
     * property that is not declared, so that it is not checked.
     */
    private fun canBeNull(end: MappingEnd): Boolean =
        when (val side = end.side) {
            is MappingSide.Internal -> {
                types.resolvePath(side.reference, end.path)?.nullable == true
            }
            is MappingSide.External -> {
                var current = side.schema
                var anyNullable = false
                for (step in side.stepsOf(end.path)) {
                    current = current.properties[step] ?: return false
                    if (current.nullable) {
                        anyNullable = true
                    }
                }

                anyNullable
            }
        }

    /**
     * Returns whether the output [end] has room for null.
     *
     * This is so when the property admits null. An optional property of a schema also has room, because a null can be
     * left out. The result is true for a property that is not declared, so that it is not checked.
     */
    private fun acceptsNull(end: MappingEnd): Boolean =
        when (val side = end.side) {
            is MappingSide.Internal -> {
                types.resolvePath(side.reference, end.path)?.property?.nullable ?: true
            }
            is MappingSide.External -> {
                val steps = side.stepsOf(end.path)
                val parent = side.at(steps.dropLast(1)) ?: return true
                val name = steps.last()
                val schema = parent.properties[name] ?: return true
                schema.nullable || name !in parent.required
            }
        }
}
