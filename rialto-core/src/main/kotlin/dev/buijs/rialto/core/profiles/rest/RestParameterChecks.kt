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
import dev.buijs.rialto.core.profiles.mapping.MappingJsonForm
import dev.buijs.rialto.core.sources.OpenApiDocument
import dev.buijs.rialto.core.utilities.orBug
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
    private val types = ContractTypes(contract)
    private val forms = MappingContractForm(contract)

    /**
     * One parameter that the operation at [reference] has.
     *
     * @property reference the `rest` reference, which differs per API source
     */
    private class Occurrence(
        val reference: String,
        val parameter: OpenApiDocument.Parameter,
    )

    /** What is wrong with one [Occurrence]. */
    private class Problem(
        val requirement: String,
        val message: String,
        val hint: String? = null,
    )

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
        val declared = bindings.flatMap { binding -> binding.parameters.map { Occurrence(binding.reference, it) } }
        val wire = wireOf(name, operation)
        // The wire names query parameters. One in the path with the same name is another parameter.
        val occurrences = declared.filter { it.parameter.inPath || it.parameter.name !in wire }
        checkMapped(operation, occurrences, parametersAt)
        operation.parameters.forEach { (parameter, path) ->
            val entryAt = parametersAt / parameter
            if (declared.none { it.parameter.name == parameter }) {
                val references = bindings.joinToString(" or ") { it.reference }
                reportError(Problem(NO_PARAMETER, "'$parameter' is no path or query parameter of $references"), entryAt)
            } else {
                checkEntry(operation, occurrences, parameter, path, entryAt)
            }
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

    /** Checks that `parameters` maps each of the [occurrences] (R1.5b). */
    private fun checkMapped(
        operation: Operation,
        occurrences: List<Occurrence>,
        at: Pointer,
    ) {
        occurrences
            .filter { it.parameter.name !in operation.parameters }
            .distinctBy { it.reference to it.parameter.name }
            .forEach {
                val parameter = it.parameter.name
                val problem =
                    Problem(
                        requirement = NOT_MAPPED,
                        message = "Parameter '$parameter' of ${it.reference} is not mapped",
                        hint = "Map it to a property, such as {$parameter: id}",
                    )
                reportError(problem, at)
            }
    }

    /**
     * Checks the entry that maps each of the [occurrences] with the name [parameter] to the property at [path].
     *
     * Each requirement is reported once, for the first parameter that breaks it. The same mistake is often in every
     * version of the API.
     */
    private fun checkEntry(
        operation: Operation,
        occurrences: List<Occurrence>,
        parameter: String,
        path: String,
        at: Pointer,
    ) {
        occurrences
            .filter { it.parameter.name == parameter }
            .flatMap { problemsOf(it, operation, occurrences, path) }
            .distinctBy { it.requirement }
            .forEach { reportError(it, at) }
    }

    /** Returns what is wrong when [occurrence], one of the [occurrences], maps to the property at [path]. */
    private fun problemsOf(
        occurrence: Occurrence,
        operation: Operation,
        occurrences: List<Occurrence>,
        path: String,
    ): List<Problem> {
        val owner =
            ownerOf(operation, occurrence, path)
                ?: return listOf(unresolved(path, candidatesFor(operation, occurrence)))

        val element = elementOn(owner, path)
        if (element != null && !element.addressed) {
            val message = "'$path' goes through a list, but does not end at the identity of its element"
            return listOf(Problem(NO_IDENTITY, message))
        }

        val siblings = occurrences.filter { it.reference == occurrence.reference }
        val partOfIdentity = element?.let { partOfIdentity(it, operation, siblings, path, owner) }
        return listOfNotNull(partOfIdentity, otherType(occurrence, owner, path))
    }

    private fun unresolved(
        path: String,
        candidates: List<String>,
    ): Problem =
        if (candidates.isEmpty()) {
            Problem(
                requirement = NO_PROPERTY,
                message = "'$path' belongs to no type, because the operation names none",
                hint = "Name the type that has the property as the subject of the operation",
            )
        } else {
            Problem(
                requirement = NO_PROPERTY,
                message = "'$path' is not a property of ${candidates.joinToString(" or ")}",
            )
        }

    /** Returns the first type or shape that has the property at [path], or null when none has (R1.5d). */
    private fun ownerOf(
        operation: Operation,
        occurrence: Occurrence,
        path: String,
    ): String? = candidatesFor(operation, occurrence).firstOrNull { types.resolvePath(it, path) != null }

    /**
     * Returns the types and shapes that can have the property of a parameter, in the order in which they count (R1.5d).
     *
     * A parameter in the path of an operation with a subject belongs to the subject.
     */
    private fun candidatesFor(
        operation: Operation,
        occurrence: Occurrence,
    ): List<String> {
        val subject = operation.subject?.type
        return if (subject != null && occurrence.parameter.inPath) {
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
     * @property type the named type of the element
     * @property rest the path within the element, such as `id`
     * @property identity the identity properties of the element, which are none when it is not an entity. For a union,
     *   they are those of all its variants.
     */
    private class Element(
        val collection: String,
        val type: String,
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
                Element(
                    collection = collection,
                    type = type,
                    rest = segments.drop(length).joinToString("."),
                    identity = identityOf(type),
                )
            }
        }
    }

    /**
     * Returns the problem that the parameters do not give the whole identity of [element], or null when they do (R1.5e).
     *
     * The [siblings] are the parameters of one API source. Only those that map to a property of the same [owner] count.
     *
     * **Unions.** Variants can name the same identity differently (D2.6). A path only reaches the properties that they
     * share, so no parameters can then give the whole identity.
     */
    private fun partOfIdentity(
        element: Element,
        operation: Operation,
        siblings: List<Occurrence>,
        path: String,
        owner: String,
    ): Problem? {
        val reachable = types.knownPropertiesOf(element.type)
        val isUnion = contract.types.getValue(element.type) is TypeDecl.Union
        if (isUnion && !reachable.keys.containsAll(element.identity)) {
            return Problem(
                requirement = NO_IDENTITY,
                message =
                    "'$path' is only a part of the identity of an element, because the variants of ${element.type} " +
                        "name their identity differently",
                hint = "Give the variants of ${element.type} the same identity properties",
            )
        }

        val mapped =
            siblings.mapNotNull { sibling ->
                operation.parameters[sibling.parameter.name]
                    ?.takeIf { ownerOf(operation, sibling, it)?.let(::shaped) == shaped(owner) }
            }

        val missing = element.identity.map { "${element.collection}.$it" } - mapped.toSet()
        if (missing.isEmpty()) {
            return null
        }

        val parts = missing.joinToString(" and ")
        return Problem(
            requirement = NO_IDENTITY,
            message = "'$path' is only a part of the identity of an element, without $parts",
            hint = "Map a parameter to each part of the identity",
        )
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

    /** Returns the identity properties of the type [name], or those of every variant when it is a union. */
    private fun identityOf(name: String): Set<String> =
        when (val declaration = contract.types.getValue(name)) {
            is TypeDecl.Entity -> {
                declaration.identity.toSet()
            }
            is TypeDecl.Union -> {
                declaration.variants.values
                    .flatMap(::identityOf)
                    .toSet()
            }
            else -> {
                emptySet()
            }
        }

    /** Returns the problem that [occurrence] has another type than the property at [path] of [owner] (R1.5f). */
    private fun otherType(
        occurrence: Occurrence,
        owner: String,
        path: String,
    ): Problem? {
        val parameter = occurrence.parameter.schema?.let(MappingJsonForm::of) ?: return null
        val property = forms.formOf(owner, path) ?: return null
        if (MappingJsonForm.correspond(parameter, property)) {
            return null
        }

        val place = if (occurrence.parameter.inPath) "path" else "query"
        return Problem(
            requirement = OTHER_TYPE,
            message =
                "The $place parameter of ${occurrence.reference} is ${parameter.describe()} and '$path' is " +
                    "${property.describe()}, so they do not correspond",
        )
    }

    private fun reportError(
        problem: Problem,
        pointer: Pointer,
    ) = context.error(Code.PARAMETER, problem.message, pointer.text, problem.hint, problem.requirement)

    private companion object {
        const val NOT_MAPPED = "R1.5b"
        const val NO_PARAMETER = "R1.5c"
        const val NO_PROPERTY = "R1.5d"
        const val NO_IDENTITY = "R1.5e"
        const val OTHER_TYPE = "R1.5f"
    }
}
