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

import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.Operation
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.core.model.api.TypeExpression
import dev.buijs.rialto.core.profiles.mapping.MappingContractForm
import dev.buijs.rialto.core.profiles.mapping.MappingContractProperty
import dev.buijs.rialto.core.validation.ContractTypes

/** Judges whether the parameters that lead to an element of a list or set give its whole identity (R1.5e). */
internal class RestParameterIdentity(
    private val contract: Contract,
    private val owners: RestParameterOwners,
) {
    private val types = ContractTypes(contract)
    private val forms = MappingContractForm(contract)

    /**
     * An element of a list or set that a property path continues through.
     *
     * @property property the property at the end of the path
     * @property collection the path of the list or set, such as `lines` of `lines.id`
     * @property type the named type of the element
     * @property rest the path within the element, such as `id`
     * @property identity the identity properties of the element, which are none when it is not an entity. For a union,
     *   they are those of all its variants.
     */
    class Element(
        val property: MappingContractProperty,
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
     * Returns the element that the path of [property] leads to, or null when the path continues through no list or set.
     *
     * Only the last list or set on the path counts.
     */
    fun elementOn(property: MappingContractProperty): Element? {
        val segments = property.path.split('.')
        return (segments.size - 1 downTo 1).firstNotNullOfOrNull { length ->
            val collection = segments.take(length).joinToString(".")
            elementTypeAt(MappingContractProperty(property.owner, collection))?.let { type ->
                Element(
                    property = property,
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
     * The [siblings] are the parameters of one API source. Only those that map to a property of the
     * same type count.
     *
     * **Unions.** Variants can name the same identity differently (D2.6). A path only reaches the properties that they
     * share, so no parameters can then give the whole identity.
     */
    fun problemOf(
        element: Element,
        operation: Operation,
        siblings: List<RestParameter>,
    ): RestParameterProblem? {
        val path = element.property.path
        val reachable = types.knownPropertiesOf(element.type)
        val isUnion = contract.types.getValue(element.type) is TypeDecl.Union
        if (isUnion && !reachable.keys.containsAll(element.identity)) {
            return RestParameterProblem(
                requirement = REQUIREMENT,
                message =
                    "'$path' is only a part of the identity of an element, because the variants of ${element.type} " +
                        "name their identity differently",
                hint = "Give the variants of ${element.type} the same identity properties",
            )
        }

        val mapped =
            siblings
                .mapNotNull { owners.propertyOf(operation, it) }
                .filter { shaped(it.owner) == shaped(element.property.owner) }
                .map { it.path }

        val missing = element.identity.map { "${element.collection}.$it" } - mapped.toSet()
        if (missing.isEmpty()) {
            return null
        }

        val parts = missing.joinToString(" and ")
        return RestParameterProblem(
            requirement = REQUIREMENT,
            message = "'$path' is only a part of the identity of an element, without $parts",
            hint = "Map a parameter to each part of the identity",
        )
    }

    /** Returns the source of the shape [name], or [name] itself when it is a type. */
    private fun shaped(name: String): String = contract.shapes[name]?.source ?: name

    /** Returns the named type of the elements of the list or set [at] this place, or null when there is none there. */
    private fun elementTypeAt(at: MappingContractProperty): String? {
        val element =
            when (val expression = forms.expressionOf(at)) {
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

    private companion object {
        const val REQUIREMENT = "R1.5e"
    }
}
