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
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.core.model.api.TypeExpression
import dev.buijs.rialto.core.profiles.mapping.MappingContractForm
import dev.buijs.rialto.core.profiles.mapping.MappingEnd
import dev.buijs.rialto.core.profiles.mapping.MappingJsonForm
import dev.buijs.rialto.core.profiles.mapping.MappingSide
import dev.buijs.rialto.core.sources.OpenApiDocument
import dev.buijs.rialto.core.utilities.orBug
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/** Checks that each path and query parameter of the API corresponds to a property (R1.5, `RIALTO-P015`). */
internal class RestParameterChecks(
    private val context: CheckContext,
) {
    private val contract = context.contract
    private val types = ContractTypes(contract)
    private val forms = MappingContractForm(contract)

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
        checkMapped(operation, bindings, wireOf(name, operation), parametersAt)
        operation.parameters.forEach { (parameter, path) ->
            checkEntry(operation, bindings, parameter, path, parametersAt / parameter)
        }
    }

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

    /** Checks that `parameters` maps each parameter of each API source, except those of the [wire] (R1.5b). */
    private fun checkMapped(
        operation: Operation,
        bindings: List<RestBinding>,
        wire: Set<String>,
        at: Pointer,
    ) {
        bindings.forEach { binding ->
            val names = binding.parameters.map { it.name }.toSet()
            (names - wire - operation.parameters.keys).forEach { parameter ->
                reportError(
                    requirement = NOT_MAPPED,
                    message = "Parameter '$parameter' of ${binding.reference} is not mapped",
                    pointer = at,
                    hint = "Map it to a property, such as {$parameter: id}",
                )
            }
        }
    }

    /** Checks the entry of `parameters` that maps [parameter] to the property at [path]. */
    private fun checkEntry(
        operation: Operation,
        bindings: List<RestBinding>,
        parameter: String,
        path: String,
        at: Pointer,
    ) {
        val declared = bindings.flatMap { it.parameters }.filter { it.name == parameter }
        if (declared.isEmpty()) {
            reportError(
                requirement = NO_PARAMETER,
                message = "'$parameter' is no path or query parameter of ${bindings.joinToString(
                    " or ",
                ) { it.reference }}",
                pointer = at,
            )
            return
        }

        val owner = ownerOf(operation, declared, path)
        if (owner == null) {
            val candidates = candidatesFor(operation, declared)
            reportError(
                requirement = NO_PROPERTY,
                message = unresolved(path, candidates),
                pointer = at,
                hint =
                    if (candidates.isEmpty()) {
                        "Name the type that has the property as the subject of the operation"
                    } else {
                        null
                    },
            )
            return
        }

        val element = elementOn(owner, path)
        if (element != null && !element.addressed) {
            reportError(
                requirement = NO_IDENTITY,
                message = "'$path' goes through a list, but does not end at the identity of its element",
                pointer = at,
            )
            return
        }

        val missing = element?.let { missingFor(it, operation, bindings, parameter, owner) }.orEmpty()
        if (missing.isNotEmpty()) {
            reportError(
                requirement = NO_IDENTITY,
                message = "'$path' is only a part of the identity of an element, without ${missing.joinToString(
                    " and ",
                )}",
                pointer = at,
                hint = "Map a parameter to each part of the identity",
            )
        }

        checkTypes(declared, owner, path, at)
    }

    private fun unresolved(
        path: String,
        candidates: List<String>,
    ): String =
        if (candidates.isEmpty()) {
            "'$path' belongs to no type, because the operation names none"
        } else {
            "'$path' is not a property of ${candidates.joinToString(" or ")}"
        }

    /** Returns the first type or shape that has the property at [path], or null when none has (R1.5d). */
    private fun ownerOf(
        operation: Operation,
        declared: List<OpenApiDocument.Parameter>,
        path: String,
    ): String? = candidatesFor(operation, declared).firstOrNull { types.resolvePath(it, path) != null }

    /**
     * Returns the types and shapes that can have the property of a parameter, in the order in which they count (R1.5d).
     *
     * A parameter in the path of an operation with a subject belongs to the subject.
     */
    private fun candidatesFor(
        operation: Operation,
        declared: List<OpenApiDocument.Parameter>,
    ): List<String> {
        val subject = operation.subject?.type
        return if (subject != null && declared.any { it.inPath }) {
            listOf(subject)
        } else {
            listOfNotNull(
                operation.input,
                subject,
                operation.outputType,
                operation.transitionRef?.entity,
                operation.link?.owner,
            ).distinct()
        }
    }

    /**
     * An element of a list or set that a property path continues through.
     *
     * @property collection the path of the list or set, such as `lines` of `lines.id`
     * @property rest the path within the element, such as `id`
     * @property identity the identity properties of the element, which are none when it is not an entity
     */
    private class Element(
        val collection: String,
        val rest: String,
        val identity: Set<String>,
    ) {
        /** Whether the path ends at an identity property of the element. */
        val addressed: Boolean
            get() = rest in identity
    }

    /**
     * Returns the element that [path] on [owner] leads to, or null when the path continues through no list or set.
     *
     * Only the last list or set on the path counts.
     */
    private fun elementOn(
        owner: String,
        path: String,
    ): Element? {
        val segments = path.split('.')
        return (segments.size - 1 downTo 1).firstNotNullOfOrNull { length ->
            val collection = segments.take(length).joinToString(".")
            elementTypeAt(owner, collection)?.let { type ->
                Element(collection, segments.drop(length).joinToString("."), identityOf(type))
            }
        }
    }

    /**
     * Returns the paths to the identity of [element] that no parameter next to [parameter] maps to (R1.5e).
     *
     * Each source that has the [parameter] needs all of them. Only a parameter of the same [owner] counts.
     */
    private fun missingFor(
        element: Element,
        operation: Operation,
        bindings: List<RestBinding>,
        parameter: String,
        owner: String,
    ): Set<String> {
        val needed = element.identity.map { "${element.collection}.$it" }.toSet()
        return bindings
            .map { binding -> binding.parameters.groupBy { it.name } }
            .filter { parameter in it }
            .flatMap { declared ->
                val mapped =
                    operation.parameters.filter { (name, path) ->
                        name in declared &&
                            ownerOf(operation, declared.getValue(name), path)?.let(::shaped) == shaped(owner)
                    }

                needed - mapped.values.toSet()
            }.toSet()
    }

    /** Returns the source of the shape [name], or [name] itself when it is a type. */
    private fun shaped(name: String): String = contract.shapes[name]?.source ?: name

    /** Returns the named type of the elements of the list or set at [path], or null when there is none there. */
    private fun elementTypeAt(
        owner: String,
        path: String,
    ): String? {
        val property = types.resolvePath(owner, path).orBug("The path '$path' of '$owner' does not resolve").property
        val element =
            when (val expression = property.typeExpression) {
                is TypeExpression.ListOf -> expression.element
                is TypeExpression.SetOf -> expression.element
                else -> return null
            }

        // The path goes on after the collection, so its elements have properties.
        return (element as TypeExpression.Named).name
    }

    /** Returns the identity properties of the type [name], which are none when it is not an entity. */
    private fun identityOf(name: String): Set<String> =
        when (val declaration = contract.types.getValue(name)) {
            is TypeDecl.Entity -> declaration.identity.toSet()
            is TypeDecl.Union -> types.knownPropertiesOf(name).keys
            else -> emptySet()
        }

    /** Checks that each of the [declared] parameters corresponds to the property at [path] of [owner] (R1.5f). */
    private fun checkTypes(
        declared: List<OpenApiDocument.Parameter>,
        owner: String,
        path: String,
        at: Pointer,
    ) {
        val property = forms.formOf(MappingEnd(MappingSide.of(owner, contract, context.sources), path)) ?: return
        val mismatch =
            declared
                .mapNotNull { it.schema }
                .map(MappingJsonForm::of)
                .firstOrNull { !MappingJsonForm.correspond(it, property) }
        if (mismatch != null) {
            reportError(
                requirement = OTHER_TYPE,
                message =
                    "The parameter is ${mismatch.describe()} and '$path' is ${property.describe()}, " +
                        "so they do not correspond",
                pointer = at,
            )
        }
    }

    private fun reportError(
        requirement: String,
        message: String,
        pointer: Pointer,
        hint: String? = null,
    ) = context.error(Code.PARAMETER, message, pointer.text, hint, requirement)

    private companion object {
        const val NOT_MAPPED = "R1.5b"
        const val NO_PARAMETER = "R1.5c"
        const val NO_PROPERTY = "R1.5d"
        const val NO_IDENTITY = "R1.5e"
        const val OTHER_TYPE = "R1.5f"
    }
}
