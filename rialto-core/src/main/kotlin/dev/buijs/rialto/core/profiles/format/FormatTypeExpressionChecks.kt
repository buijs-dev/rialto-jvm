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

package dev.buijs.rialto.core.profiles.format

import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.core.model.api.TypeExpression
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.Pointer

/**
 * A type expression in the contract and its location.
 *
 * @property wraps whether this is the scalar that a value type wraps, of which only the form is checked
 * @property property the property that has this type, or null when the expression is not the type of a property
 */
internal data class FormatTypeUse(
    val text: String,
    val pointer: Pointer,
    val wraps: Boolean = false,
    val property: Property? = null,
)

/**
 * Returns the type expressions of the `types` section.
 *
 * These are the scalar that each value type wraps and the type of each declared property. A projection has no type
 * expressions, because it lists property paths.
 */
internal fun Contract.typeExpressions(): List<FormatTypeUse> =
    buildList {
        types.forEach { (name, type) ->
            val at = Pointer.of(ContractKeys.TYPES, name)
            val wraps = (type as? TypeDecl.Value)?.wraps
            if (wraps != null) {
                add(FormatTypeUse(text = wraps, pointer = at / ContractKeys.WRAPS, wraps = true))
            }

            // A projection lists property paths, not types.
            type.declared.forEach { (property, declaration) ->
                val pointer = at / ContractKeys.PROPERTIES / property / ContractKeys.TYPE
                add(FormatTypeUse(text = declaration.type, pointer = pointer, property = declaration))
            }
        }
    }

/** Returns the type expressions of the `views` section, which are the contexts of the slots. */
internal fun Contract.slotExpressions(): List<FormatTypeUse> =
    buildList {
        views.forEach { (name, view) ->
            view.slots.forEach { (slot, declaration) ->
                val at = Pointer.of(ContractKeys.VIEWS, name, ContractKeys.SLOTS, slot, ContractKeys.CONTEXT)
                add(FormatTypeUse(text = declaration.context, pointer = at))
            }
        }
    }

/**
 * Checks each type expression of the contract.
 *
 * The JSON Schema leaves these rules to the tool (K1.7):
 * - the expression can be parsed (K2.12, `RIALTO-K006`)
 * - the named types in it exist (K1.2, `RIALTO-K004`)
 * - a map key that is a named type is an enum (K2.12, `RIALTO-K006`)
 * - a `binary` is not an element of a collection or a map value (K2.11, `RIALTO-P021`)
 * - a `binary` property declares `maxSize` (K2.11, `RIALTO-P021`)
 *
 * Only the first rule applies to the scalar that a value type wraps.
 */
internal class FormatTypeExpressionChecks(
    private val context: CheckContext,
    private val references: FormatReferenceChecks,
) {
    private val types = context.contract.types

    /** Checks each of [uses], in their order. */
    fun check(uses: List<FormatTypeUse>) = uses.forEach(::check)

    private fun check(use: FormatTypeUse) {
        val expression = TypeExpression.parse(use.text)
        if (expression == null) {
            context.error(
                code = Code.TYPE_EXPRESSION,
                message = "Invalid type '${use.text}'",
                pointer = use.pointer.text,
            )
            return
        }

        if (use.wraps) {
            return
        }

        expression.names().forEach { references.check(Reference.Name(ReferenceKind.TYPE, it, use.pointer)) }
        mapKey(expression, use.pointer)
        binary(expression, use)
    }

    private fun mapKey(
        expression: TypeExpression,
        at: Pointer,
    ) {
        val key = ((expression as? TypeExpression.MapOf)?.key as? TypeExpression.Named)?.name ?: return
        val declaration = types[key]
        if (declaration != null && declaration !is TypeDecl.Enum) {
            context.error(
                code = Code.TYPE_EXPRESSION,
                message = "Map key '$key' must be an enum",
                pointer = at.text,
            )
        }
    }

    private fun binary(
        expression: TypeExpression,
        use: FormatTypeUse,
    ) {
        val unbounded = use.property != null && use.property.maxSize == null
        if (expression == BINARY && unbounded) {
            context.error(
                code = Code.BINARY,
                message = "A binary property declares maxSize, the largest number of bytes it accepts",
                pointer = use.pointer.text,
            )
        }

        val element =
            when (expression) {
                is TypeExpression.ListOf -> expression.element
                is TypeExpression.SetOf -> expression.element
                is TypeExpression.MapOf -> expression.value
                else -> null
            }

        if (element == BINARY) {
            context.error(
                code = Code.BINARY,
                message = "A binary cannot be an element of a collection or a map value",
                pointer = use.pointer.text,
            )
        }
    }

    private companion object {
        /** The built-in type `binary`, which is not allowed inside collections (K2.11). */
        val BINARY = TypeExpression.Scalar(TypeExpression.Scalar.BINARY)
    }
}
