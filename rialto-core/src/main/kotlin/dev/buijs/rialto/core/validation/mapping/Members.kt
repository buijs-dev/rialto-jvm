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

import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.core.model.TypeExpression
import dev.buijs.rialto.core.validation.ContractTypes

/**
 * The values one side of an enum mapping holds: [closed] when they are only [members] (a closed enum or a
 * string schema with `enum`), open when other values occur (an extensible enum, or a string schema without
 * `enum`). The members of an open string schema are unknown: empty.
 */
internal data class Members(
    val closed: Boolean,
    val members: List<String>,
    val label: String,
    /** Whether the side is an enum of the contract, closed or extensible. */
    val contractEnum: Boolean = false,
) {
    /** Whether the side makes a mapping an enum mapping: an enum of the contract, or a string schema with `enum`. */
    val enum: Boolean get() = contractEnum || closed

    /** Whether the members of the side are known: those of an enum, or of a string schema with `enum`. */
    val known: Boolean get() = closed || members.isNotEmpty()
}

/** Looks up the [Members] at a path of a mapping side. */
internal class MemberLookup(
    private val types: ContractTypes,
) {
    /** The values at the path [name] of [side] when it is an enum or a string; null otherwise. */
    fun of(
        side: MappingSide,
        name: String,
    ): Members? =
        when (side) {
            is MappingSide.Internal -> internal(side, name)
            is MappingSide.External -> external(side, name)
        }

    /** The contract property at the path [name]: a property, or `<p>.<q>`, `q` of the type of `p`. */
    private fun internal(
        side: MappingSide.Internal,
        name: String,
    ): Members? {
        val property = types.resolvePath(side.reference, name)?.property
        val label = "${side.reference}.$name"
        return when (val declaration = property?.let { types.declarationOf(it.typeExpression) }) {
            is TypeDecl.Enum -> {
                Members(
                    closed = !declaration.extensible,
                    members = declaration.members,
                    label = "enum of $label",
                    contractEnum = true,
                )
            }
            else -> {
                Members(closed = false, members = emptyList(), label = "string $label")
                    .takeIf { property?.type == TypeExpression.Scalar.STRING }
            }
        }
    }

    /**
     * The values of the external schema at the path [name]: closed for a string schema with `enum`, open for one
     * without, null for a schema of any other type. The null in the `enum` of a nullable schema is no member, and
     * without `type` an `enum` of strings only makes it a string schema as well. A schema composed of several has
     * the type and the members all of them admit (M2.8), see [ExternalSchema].
     */
    private fun external(
        side: MappingSide.External,
        name: String,
    ): Members? {
        val schema = side.at(name) ?: return null
        val label = "values of ${side.reference}/$name"
        val text = JSON_STRING in schema.types.orEmpty()
        val values = schema.enum?.filterNot { it.isNull }
        val strings = values.orEmpty().filter { it.isString }.map { it.asString() }
        val untyped = schema.types == null && strings.size == values?.size
        return when {
            values == null -> Members(closed = false, members = emptyList(), label = label).takeIf { text }
            text || untyped -> Members(closed = true, members = strings, label = label)
            else -> null
        }
    }

    private companion object {
        /** The JSON Schema type of a string. */
        const val JSON_STRING = "string"
    }
}
