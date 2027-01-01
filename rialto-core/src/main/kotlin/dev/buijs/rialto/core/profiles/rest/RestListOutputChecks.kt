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
package dev.buijs.rialto.core.profiles.rest

import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.Operation
import dev.buijs.rialto.core.profiles.mapping.MappingContractForm
import dev.buijs.rialto.core.profiles.mapping.MappingJsonForm
import dev.buijs.rialto.core.profiles.mapping.MappingSide
import dev.buijs.rialto.core.sources.api.Schema
import dev.buijs.rialto.core.sources.api.SourceRef
import dev.buijs.rialto.core.utilities.orBug
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks the operations with `output: list<T>`, which return a plain list (R2.7, `RIALTO-P033`).
 *
 * The schema of `T` is the one that a mapping pairs with `T` in the same API source. Without such a mapping, the items
 * only have to correspond to the form of `T` (M3.13).
 */
internal class RestListOutputChecks(
    private val context: CheckContext,
) {
    private val contract = context.contract
    private val forms = MappingContractForm(contract)

    /** Checks the output of [operation] at the pointer [at]. */
    fun check(
        operation: Operation,
        bindings: List<RestBinding>,
        at: Pointer,
    ) {
        if (!operation.outputList) {
            if (operation.maxItems != null) {
                reportError(
                    requirement = MAXIMUM,
                    message = "maxItems belongs to a plain list, and the output is not list<T>",
                    pointer = at / ContractKeys.MAX_ITEMS,
                )
            }

            return
        }

        if (operation.maxItems == null) {
            reportError(
                requirement = MAXIMUM,
                message = "The output is ${operation.output}, and no maxItems says how long it can get",
                pointer = at / ContractKeys.OUTPUT,
                hint = "Add a maximum, such as maxItems: 10",
            )
        }

        val element = operation.outputType.orBug("A plain list has an output type")
        if (operation.list == null) {
            bindings.forEach { checkResponse(it, element, operation.maxItems, at) }
        } else {
            // Its response is a page, so only the output is wrong.
            reportError(
                requirement = PAGED,
                message = "The output is ${operation.output}, and a list with pages has the output $element",
                pointer = at / ContractKeys.LIST,
            )
        }
    }

    /**
     * Checks that each success response of [binding] has a JSON body, and that each body is an array of [element]
     * (R2.7c). The array can hold the declared [maximum] of elements (R2.7d).
     */
    private fun checkResponse(
        binding: RestBinding,
        element: String,
        maximum: Int?,
        at: Pointer,
    ) {
        val responses = binding.successResponses
        val bodies = responses.flatten()
        val problem =
            when {
                bodies.isEmpty() -> "has no success response with a JSON body"
                responses.any { it.isEmpty() } -> "has a success response without a JSON body"
                bodies.any { ARRAY !in it.types.orEmpty() } -> "does not return an array"
                bodies.any {
                    !holds(
                        element,
                        it.items,
                        binding.source,
                    )
                } -> "returns an array that does not hold $element"
                else -> null
            }

        if (problem == null) {
            checkMaximum(binding, maximum, at / ContractKeys.MAX_ITEMS)
            return
        }

        reportError(
            requirement = RESPONSE,
            message = "The output is list<$element>, but ${binding.reference} $problem",
            pointer = at / ContractKeys.OUTPUT,
        )
    }

    /** Checks that the [maximum] is not higher than the one that an array of [binding] declares (R2.7d). */
    private fun checkMaximum(
        binding: RestBinding,
        maximum: Int?,
        at: Pointer,
    ) {
        val allowed =
            binding.successResponses
                .flatten()
                .flatMap { it.nodes }
                .map { it.path(ContractKeys.MAX_ITEMS) }
                .filter { it.isNumber }
                .minByOrNull { it.asDouble() }
        if (maximum != null && allowed != null && maximum > allowed.asDouble()) {
            reportError(
                requirement = HIGHER_MAXIMUM,
                message = "maxItems is $maximum, but ${binding.reference} returns at most ${allowed.asString()}",
                pointer = at,
            )
        }
    }

    /** Returns whether the [items] of an array in [source] are [element]. An array without `items` does not say so. */
    private fun holds(
        element: String,
        items: Schema?,
        source: String,
    ): Boolean {
        if (items == null) {
            return false
        }

        val mapped = mappedSchemas(element, source)
        return if (mapped.isEmpty()) {
            MappingJsonForm.correspond(forms.formOf(element), MappingJsonForm.of(items))
        } else {
            mapped.any { schema -> schema.itself.any { node -> items.itself.any { it === node } } }
        }
    }

    /** Returns the schemas in [source] that a mapping pairs with [element]. */
    private fun mappedSchemas(
        element: String,
        source: String,
    ): List<Schema> =
        contract.mappings
            .filter { element == it.source || element == it.target }
            .map { if (element == it.source) it.target else it.source }
            .filter { '#' in it && SourceRef.of(it).source == source }
            .map { (MappingSide.of(it, contract, context.sources) as MappingSide.External).schema }

    private fun reportError(
        requirement: String,
        message: String,
        pointer: Pointer,
        hint: String? = null,
    ) = context.error(Code.LIST_OUTPUT, message, pointer.text, hint, requirement)

    private companion object {
        const val MAXIMUM = "R2.7a"
        const val PAGED = "R2.7b"
        const val RESPONSE = "R2.7c"
        const val HIGHER_MAXIMUM = "R2.7d"
        const val ARRAY = "array"
    }
}
