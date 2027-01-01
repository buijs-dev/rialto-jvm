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

import dev.buijs.rialto.core.profiles.mapping.MappingContractForm
import dev.buijs.rialto.core.profiles.mapping.MappingContractProperty
import dev.buijs.rialto.core.profiles.mapping.MappingJsonForm
import dev.buijs.rialto.core.profiles.mapping.MappingMemberPlace
import dev.buijs.rialto.core.profiles.mapping.MappingOwnEntries
import dev.buijs.rialto.core.sources.api.Schema
import dev.buijs.rialto.core.validation.CheckContext

/**
 * Compares the schema of a parameter with the type of its property (R1.5f).
 *
 * The two correspond as the values of a mapping do (M3.13). An object, such as a value object, also needs a mapping of
 * its own. That mapping goes from the parameter toward the contract, because a server reads the parameter.
 */
internal class RestParameterTypes(
    context: CheckContext,
) {
    private val forms = MappingContractForm(context.contract)
    private val ownEntries = MappingOwnEntries(context)

    /**
     * Returns why [parameter] does not fit [property].
     *
     * The result is null when they correspond. It is also null when one of them has no known form, such as a parameter
     * whose content is plain text.
     */
    fun problemOf(
        parameter: RestParameter,
        property: MappingContractProperty,
    ): RestParameterProblem? {
        val schema = parameter.schema ?: return null
        val propertyForm = forms.formOf(property) ?: return null
        val form = MappingJsonForm.of(schema)
        val label = "${if (parameter.inPath) "path" else "query"} parameter of ${parameter.reference}"
        return when {
            !MappingJsonForm.correspond(form, propertyForm) -> {
                RestParameterProblem(
                    requirement = REQUIREMENT,
                    message =
                        "The $label is ${form.describe()} and '${property.path}' is " +
                            "${propertyForm.describe()}, so they do not correspond",
                )
            }
            // A reference that is sent as a scalar identity needs no mapping of its own.
            MappingJsonForm.byIdentity(form, propertyForm) -> {
                null
            }
            else -> {
                missingMapping(schema, property, parameter.reference.substringBefore('#'), label)
            }
        }
    }

    /**
     * Returns the problem that no mapping leads from [schema] toward the type of [property], or null when none is needed.
     *
     * For a list or a map, the schema of its elements or values counts. A schema that holds only null has
     * nothing to map.
     */
    private fun missingMapping(
        schema: Schema,
        property: MappingContractProperty,
        source: String,
        label: String,
    ): RestParameterProblem? {
        val types = forms.ownTypesOf(property)
        val place = MappingMemberPlace.within(forms.expressionOf(property))
        val placed = place.of(schema)
        val type = types.firstOrNull() ?: return null
        if (listOfNotNull(schema, placed).any { it.holdsOnlyNull }) {
            return null
        }

        val named = placed?.named
        if (named == null) {
            return RestParameterProblem(
                requirement = REQUIREMENT,
                message =
                    "$type needs a mapping of its own, but the schema of ${place.label("the $label")} is no " +
                        $$"$ref to a schema",
                hint = "Name the schema under components/schemas and map it toward $type",
            )
        }

        val from = MappingOwnEntries.schema(source, named)
        return if (types.any { ownEntries.maps(from, MappingOwnEntries.End.Contract(it)) }) {
            null
        } else {
            RestParameterProblem(
                requirement = REQUIREMENT,
                message = "No mapping maps $from toward $type, as ${place.label("the $label")} needs",
                hint = "Add an entry to mappings with the source $from, the target $type and the direction toTarget",
            )
        }
    }

    private companion object {
        const val REQUIREMENT = "R1.5f"
    }
}
