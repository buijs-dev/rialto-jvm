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
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks that each path and query parameter of the API corresponds to a property (R1.5, `RIALTO-P015`).
 *
 * One entry of `parameters` is for every parameter with its name. Each of those is checked on its own, because a
 * parameter in the path can belong to another type than one in the query (R1.5d).
 */
internal class RestParameterChecks(
    private val context: CheckContext,
) {
    private val contract = context.contract
    private val owners = RestParameterOwners(ContractTypes(contract))
    private val identity = RestParameterIdentity(contract, owners)
    private val types = RestParameterTypes(context)

    /** Checks the `parameters` of [operation], the operation [name] at the pointer [at]. */
    fun check(
        name: String,
        operation: Operation,
        bindings: List<RestBinding>,
        at: Pointer,
    ) {
        if (bindings.isEmpty()) {
            return
        }

        val parametersAt = at / ContractKeys.PARAMETERS
        val declared = bindings.flatMap { binding -> binding.parameters.map { RestParameter(binding.reference, it) } }
        val wire = wireOf(name, operation)
        // The wire names query parameters. One in the path with the same name is another parameter.
        val mappable = declared.filter { it.inPath || it.name !in wire }
        checkMapped(operation, mappable, parametersAt)
        operation.parameters.keys.forEach { parameter ->
            val entryAt = parametersAt / parameter
            when {
                declared.none { it.name == parameter } -> {
                    val references = bindings.joinToString(" or ") { it.reference }
                    val message = "'$parameter' is no path or query parameter of $references"
                    reportError(RestParameterProblem(NO_PARAMETER, message), entryAt)
                }
                mappable.none { it.name == parameter } -> {
                    reportError(ofTheWire(parameter), entryAt)
                }
                else -> {
                    checkEntry(operation, mappable, parameter, entryAt)
                }
            }
        }
    }

    private fun ofTheWire(parameter: String): RestParameterProblem =
        RestParameterProblem(
            requirement = WIRE_PARAMETER,
            message = "'$parameter' is a parameter of list.wire, so it maps to no property",
            hint = "Remove '$parameter' from parameters",
        )

    /** Returns the parameters that `list.wire` names, in [operation] or in a list whose elements it counts (R1.5a). */
    private fun wireOf(
        name: String,
        operation: Operation,
    ): Set<String> {
        val counted =
            contract.operations.values
                .mapNotNull { it.list }
                .filter { it.count?.operation == name }
        return (listOfNotNull(operation.list) + counted)
            .mapNotNull { it.wire }
            .flatMap { it.parameters.values }
            .toSet()
    }

    /** Checks that `parameters` maps each of the [parameters] (R1.5b). */
    private fun checkMapped(
        operation: Operation,
        parameters: List<RestParameter>,
        at: Pointer,
    ) {
        parameters
            .filter { it.name !in operation.parameters }
            .distinctBy { it.reference to it.name }
            .forEach {
                val parameter = it.name
                val problem =
                    RestParameterProblem(
                        requirement = NOT_MAPPED,
                        message = "Parameter '$parameter' of ${it.reference} is not mapped",
                        hint = "Map it to a property, such as {$parameter: id}",
                    )
                reportError(problem, at)
            }
    }

    /**
     * Checks the entry that maps each of the [parameters] with this [name] to a property.
     *
     * Each requirement is reported once, for the first parameter that breaks it. The same mistake is often in every
     * version of the API.
     */
    private fun checkEntry(
        operation: Operation,
        parameters: List<RestParameter>,
        name: String,
        at: Pointer,
    ) {
        parameters
            .filter { it.name == name }
            .flatMap { problemsOf(it, operation, parameters) }
            .distinctBy { it.requirement }
            .forEach { reportError(it, at) }
    }

    /** Returns what is wrong with the entry of [operation] for [parameter], which is one of the [parameters]. */
    private fun problemsOf(
        parameter: RestParameter,
        operation: Operation,
        parameters: List<RestParameter>,
    ): List<RestParameterProblem> {
        val property = owners.propertyOf(operation, parameter) ?: return listOf(unresolved(parameter, operation))
        val element = identity.elementOn(property)
        if (element != null && !element.addressed) {
            val message = "'${property.path}' goes through a list, but does not end at the identity of its element"
            return listOf(RestParameterProblem(NO_IDENTITY, message))
        }

        val siblings = parameters.filter { it.reference == parameter.reference }
        val partOfIdentity = element?.let { identity.problemOf(it, operation, siblings) }
        return listOfNotNull(partOfIdentity, types.problemOf(parameter, property))
    }

    private fun unresolved(
        parameter: RestParameter,
        operation: Operation,
    ): RestParameterProblem {
        val path = operation.parameters.getValue(parameter.name)
        val candidates = owners.candidatesFor(operation, parameter)
        return if (candidates.isEmpty()) {
            RestParameterProblem(
                requirement = NO_PROPERTY,
                message = "'$path' belongs to no type, because the operation names none",
                hint = "Name the type that has the property as the subject of the operation",
            )
        } else {
            RestParameterProblem(
                requirement = NO_PROPERTY,
                message = "'$path' is not a property of ${candidates.joinToString(" or ")}",
            )
        }
    }

    private fun reportError(
        problem: RestParameterProblem,
        pointer: Pointer,
    ) = context.error(Code.PARAMETER, problem.message, pointer.text, problem.hint, problem.requirement)

    private companion object {
        const val NOT_MAPPED = "R1.5b"
        const val NO_PARAMETER = "R1.5c"
        const val NO_PROPERTY = "R1.5d"
        const val NO_IDENTITY = "R1.5e"
        const val WIRE_PARAMETER = "R1.5h"
    }
}
