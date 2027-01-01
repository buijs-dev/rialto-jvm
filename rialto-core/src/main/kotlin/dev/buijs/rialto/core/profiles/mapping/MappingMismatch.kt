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

/**
 * Names the requirement that two values break when their forms do not correspond (M3.13).
 *
 * [MappingJsonForm.correspond] decides whether they do. A finding names the requirement, so that its reader finds the
 * rule for this pair.
 */
internal object MappingMismatch {
    private const val ENUM = "M3.13b"
    private const val COLLECTION = "M3.13c"
    private const val NESTED = "M3.13d"
    private const val REFERENCE = "M3.13e"
    private const val SCALAR = "M3.13f"
    private const val SAME_SIDE = "M3.13g"
    private const val NO_VALUE = "M3.13h"

    /**
     * Returns the requirement that [first] and [second] break, which do not correspond.
     *
     * For two collections of the same kind it is the requirement that their elements or values break. Two schemas are not
     * searched any deeper, because a schema can contain itself.
     */
    fun requirementOf(
        first: MappingJsonForm,
        second: MappingJsonForm,
    ): String {
        val forms = listOf(first, second)
        return when {
            forms.any(::holdsNoValueButNull) -> NO_VALUE
            forms.any { it is MappingJsonForm.Reference } -> REFERENCE
            forms.any { it is MappingJsonForm.Enumerated } -> ENUM
            forms.any { it is MappingJsonForm.Composite } -> NESTED
            forms.any(::isCollection) -> requirementOfContent(first, second)
            forms.all { it is MappingJsonForm.Scalar } -> SAME_SIDE
            forms.all { it is MappingJsonForm.OfSchema } -> SAME_SIDE
            else -> SCALAR
        }
    }

    /** Returns whether [form] is a list, set or map of the contract. */
    private fun isCollection(form: MappingJsonForm): Boolean =
        form is MappingJsonForm.ListOf || form is MappingJsonForm.MapOf

    /** Returns whether [form] is a schema whose types admit no value other than null. */
    private fun holdsNoValueButNull(form: MappingJsonForm): Boolean =
        form is MappingJsonForm.OfSchema && form.schema.types == emptySet<String>()

    /** Returns the requirement that a pair breaks of which at least one side is a collection of the contract. */
    private fun requirementOfContent(
        first: MappingJsonForm,
        second: MappingJsonForm,
    ): String {
        val content =
            pairOf(elementsOf(first), elementsOf(second))
                ?: pairOf(valuesOf(first), valuesOf(second))

        return if (content == null) {
            COLLECTION
        } else {
            requirementOf(content.first, content.second)
        }
    }

    private fun pairOf(
        first: MappingJsonForm?,
        second: MappingJsonForm?,
    ): Pair<MappingJsonForm, MappingJsonForm>? =
        when {
            first == null -> null
            second == null -> null
            else -> first to second
        }

    /** Returns the form of the elements of a list or of the `items` of a schema, or null when there are none. */
    private fun elementsOf(form: MappingJsonForm): MappingJsonForm? =
        when (form) {
            is MappingJsonForm.ListOf -> form.element
            is MappingJsonForm.OfSchema -> form.schema.items?.let(MappingJsonForm::of)
            else -> null
        }

    /** Returns the form of the values of a map or of the `additionalProperties` of a schema, or null without them. */
    private fun valuesOf(form: MappingJsonForm): MappingJsonForm? =
        when (form) {
            is MappingJsonForm.MapOf -> form.value
            is MappingJsonForm.OfSchema -> form.schema.additionalProperties?.let(MappingJsonForm::of)
            else -> null
        }
}
