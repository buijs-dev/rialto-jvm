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
import dev.buijs.rialto.core.model.Mapping
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks that one mapping entry fills no property that does not admit null from one that does (M3.12, `RIALTO-P051`).
 *
 * The pairs are those of [MappingPair]. Each direction the entry declares is checked on its own, except one whose
 * converter is called with null (`nulls: pass`), which decides what null becomes.
 * A side whose nullability is unknown, such as a property a schema does not declare, is not checked.
 */
internal class NullMappingChecks(
    private val context: CheckContext,
    private val mapping: Mapping,
    private val source: MappingSide,
    private val target: MappingSide,
    private val at: Pointer,
) {
    private val types = ContractTypes(context.contract)

    fun run() {
        MappingPair.of(context.contract, mapping, source, target, at).forEach { pair ->
            pair.flows
                .filterNot { it.converterHandlesNull }
                .filter { canBeNull(it.input) && !acceptsNull(it.output) }
                .forEach { report(it, pair.pointer) }
        }
    }

    private fun report(
        flow: ValueFlow,
        pointer: Pointer,
    ) {
        val input = flow.input
        val output = flow.output
        context.error(
            code = Code.NULL_MAPPING,
            message =
                "'${output.path}' of ${output.side.reference} does not admit null, but '${input.path}' of " +
                    "${input.side.reference} does (${flow.direction})",
            pointer = pointer.text,
            hint =
                "Make both admit null, or neither; or let a converter with nulls: pass, or custom: true, " +
                    "decide what null becomes",
            requirement = "M3.12",
        )
    }

    /**
     * Returns whether the input [end] can be null: the property, or one on its path, admits null (M2.8).
     * False when unknown, so an undeclared property is not checked.
     */
    private fun canBeNull(end: MappingEnd): Boolean =
        when (val side = end.side) {
            is MappingSide.Internal -> {
                types.resolvePath(side.reference, end.path)?.nullable == true
            }
            is MappingSide.External -> {
                val names = end.path.split('.')
                val prefixes = names.indices.map { names.take(it + 1).joinToString(".") }
                val onPath = prefixes.map { side.at(it) ?: return false }
                onPath.any { it.nullable }
            }
        }

    /**
     * Returns whether the output [end] has room for null: the property admits null, or, in a schema, is not
     * required, so a null can be left out. True when unknown, so an undeclared property is not checked.
     */
    private fun acceptsNull(end: MappingEnd): Boolean =
        when (val side = end.side) {
            is MappingSide.Internal -> {
                types.resolvePath(side.reference, end.path)?.property?.nullable ?: true
            }
            is MappingSide.External -> {
                val path = end.path
                val parent = (if ('.' in path) side.at(path.substringBeforeLast('.')) else side.schema) ?: return true
                val name = path.substringAfterLast('.')
                val schema = parent.properties[name] ?: return true
                schema.nullable || name !in parent.required
            }
        }
}
