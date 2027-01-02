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

import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.MappingProperty
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.core.model.api.TypeExpression
import dev.buijs.rialto.core.sources.api.Schema
import dev.buijs.rialto.core.validation.ContractTypes

/**
 * The values that one side of an enum mapping can hold.
 *
 * @property closed whether [members] are the only values, as in a closed enum or a string schema with `enum`. An
 *   extensible enum and a string without `enum` are open, because other values can occur.
 * @property members the known values, which are empty for a string without `enum`
 * @property label the name of the side in a finding
 */
internal data class MappingMembers(
    val closed: Boolean,
    val members: List<String>,
    val label: String,
    /** Whether the side is an enum of the contract, closed or extensible. */
    val contractEnum: Boolean = false,
) {
    /**
     * Whether this side alone makes the mapping an enum mapping.
     *
     * This is true for an enum of the contract and for a string schema with `enum`.
     */
    val enum: Boolean get() = contractEnum || closed

    /** Whether the members are known, as they are for an enum and for a string schema with `enum`. */
    val known: Boolean get() = closed || members.isNotEmpty()
}

/**
 * The first key of this entry that relates the members of an enum, or null when it has none (M3.5).
 *
 * These keys are `members`, `fallback` and `unknown`.
 */
internal val MappingProperty.enumKey: String?
    get() =
        when {
            members.isNotEmpty() -> ContractKeys.MEMBERS
            fallback != null -> ContractKeys.FALLBACK
            keepsUnknown -> ContractKeys.UNKNOWN
            else -> null
        }

/**
 * The place in a property of the values that a mapping relates.
 *
 * [MappingValueChecks] looks for enum values there (M3.5), and [MappingNestedChecks] for values that need a mapping of
 * their own (M4.1).
 */
internal enum class MappingMemberPlace(
    private val prefix: String,
) {
    /** The property itself. */
    VALUE(""),

    /** The elements of a list, a set or an array schema. */
    ELEMENTS("elements of "),

    /** The values of a map, or of a schema with `additionalProperties`. */
    MAP_VALUES("map values of "),
    ;

    /** Returns the type of the values at this place in a property of type [type], or null when it has no such place. */
    fun of(type: TypeExpression): TypeExpression? =
        when (this) {
            VALUE -> type
            ELEMENTS -> elementOf(type)
            MAP_VALUES -> (type as? TypeExpression.MapOf)?.value
        }

    /** Returns the schema of the values at this place in [schema], or null when it declares none. */
    fun of(schema: Schema): Schema? =
        when (this) {
            VALUE -> schema
            ELEMENTS -> schema.items
            MAP_VALUES -> schema.additionalProperties
        }

    /** Returns how a finding names this place in the property [property]. */
    fun label(property: String): String = prefix + property

    private fun elementOf(type: TypeExpression): TypeExpression? =
        when (type) {
            is TypeExpression.ListOf -> type.element
            is TypeExpression.SetOf -> type.element
            else -> null
        }

    companion object {
        /** Returns the place of the values in a property of type [type], which are its elements when it is a list. */
        fun within(type: TypeExpression): MappingMemberPlace =
            when (type) {
                is TypeExpression.ListOf, is TypeExpression.SetOf -> ELEMENTS
                is TypeExpression.MapOf -> MAP_VALUES
                else -> VALUE
            }
    }
}

/** Looks up the [MappingMembers] at a path of a mapping side. */
internal class MappingMemberLookup(
    private val types: ContractTypes,
) {
    /** Returns whether [end] names a property that its side declares. */
    fun resolves(end: MappingEnd): Boolean =
        when (val side = end.side) {
            is MappingSide.Internal -> types.resolvePath(side.reference, end.path) != null
            is MappingSide.External -> side.at(end.path) != null
        }

    /**
     * Returns the values at [place] in the property at [end].
     *
     * The result is null when that place does not exist, or holds neither an enum nor a string.
     */
    fun of(
        end: MappingEnd,
        place: MappingMemberPlace,
    ): MappingMembers? =
        when (val side = end.side) {
            is MappingSide.Internal -> internal(side, end.path, place)
            is MappingSide.External -> external(side, end.path, place)
        }

    /**
     * Returns the values of the contract property at the path [name], or null when it is no enum or string.
     *
     * The path is a property, or a dotted path `<p>.<q>` where `q` is a property of the type of `p`.
     */
    private fun internal(
        side: MappingSide.Internal,
        name: String,
        place: MappingMemberPlace,
    ): MappingMembers? {
        val property = types.resolvePath(side.reference, name)?.property ?: return null
        val type = place.of(property.typeExpression) ?: return null
        val label = place.label("${side.reference}.$name")
        return when (val declaration = types.declarationOf(type)) {
            is TypeDecl.Enum -> {
                MappingMembers(
                    closed = !declaration.extensible,
                    members = declaration.members,
                    label = "enum of $label",
                    contractEnum = true,
                )
            }
            else -> {
                // A value object with `wraps` has the form of its scalar (M3.13).
                MappingMembers(closed = false, members = emptyList(), label = "string $label")
                    .takeIf { types.scalarOf(type)?.name == TypeExpression.Scalar.STRING }
            }
        }
    }

    /**
     * Returns the values of the external schema at the path [name].
     *
     * A string schema is closed when it has an `enum`, and open when it does not. A schema without a `type` counts as a
     * string schema when its `enum` holds only strings. A null in the `enum` is not a member.
     *
     * The result is null when there is no schema at the path, or when the schema does not admit strings. When several
     * schemas apply, the type and the members are those that all of them admit, as [Schema] describes (M2.8).
     */
    private fun external(
        side: MappingSide.External,
        name: String,
        place: MappingMemberPlace,
    ): MappingMembers? {
        val schema = side.at(name)?.let(place::of) ?: return null
        val label = "values of ${place.label("${side.reference}/$name")}"
        val allowsString = JSON_STRING in schema.types.orEmpty()
        val enumValues = schema.enum?.filterNot { it.isNull }

        if (enumValues == null) {
            return if (allowsString) MappingMembers(closed = false, members = emptyList(), label = label) else null
        }

        val stringValues = enumValues.filter { it.isString }.map { it.asString() }
        val isUntypedStringEnum = schema.types == null && stringValues.size == enumValues.size
        return if (allowsString || isUntypedStringEnum) {
            MappingMembers(closed = true, members = stringValues, label = label)
        } else {
            null
        }
    }

    private companion object {
        /** The JSON Schema type of a string. */
        const val JSON_STRING = "string"
    }
}
