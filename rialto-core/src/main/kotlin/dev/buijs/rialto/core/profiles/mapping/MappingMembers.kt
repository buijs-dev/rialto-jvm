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

import dev.buijs.rialto.core.api.model.TypeDecl
import dev.buijs.rialto.core.api.model.TypeExpression
import dev.buijs.rialto.core.api.sources.Schema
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

/** Looks up the [MappingMembers] at a path of a mapping side. */
internal class MappingMemberLookup(
    private val types: ContractTypes,
) {
    /** Returns the values at the path [name] of [side], or null when it holds neither an enum nor a string. */
    fun of(
        side: MappingSide,
        name: String,
    ): MappingMembers? =
        when (side) {
            is MappingSide.Internal -> internal(side, name)
            is MappingSide.External -> external(side, name)
        }

    /**
     * Returns the values of the contract property at the path [name], or null when it is no enum or string.
     *
     * The path is a property, or a dotted path `<p>.<q>` where `q` is a property of the type of `p`.
     */
    private fun internal(
        side: MappingSide.Internal,
        name: String,
    ): MappingMembers? {
        val property = types.resolvePath(side.reference, name)?.property
        val label = "${side.reference}.$name"
        return when (val declaration = property?.let { types.declarationOf(it.typeExpression) }) {
            is TypeDecl.Enum -> {
                MappingMembers(
                    closed = !declaration.extensible,
                    members = declaration.members,
                    label = "enum of $label",
                    contractEnum = true,
                )
            }
            else -> {
                MappingMembers(closed = false, members = emptyList(), label = "string $label")
                    .takeIf { property?.type == TypeExpression.Scalar.STRING }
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
    ): MappingMembers? {
        val schema = side.at(name) ?: return null
        val label = "values of ${side.reference}/$name"
        val text = JSON_STRING in schema.types.orEmpty()
        val values = schema.enum?.filterNot { it.isNull }
        val strings = values.orEmpty().filter { it.isString }.map { it.asString() }
        val untyped = schema.types == null && strings.size == values?.size
        return when {
            values == null -> MappingMembers(closed = false, members = emptyList(), label = label).takeIf { text }
            text || untyped -> MappingMembers(closed = true, members = strings, label = label)
            else -> null
        }
    }

    private companion object {
        /** The JSON Schema type of a string. */
        const val JSON_STRING = "string"
    }
}
