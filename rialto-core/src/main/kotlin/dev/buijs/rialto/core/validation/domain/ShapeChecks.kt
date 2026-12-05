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

package dev.buijs.rialto.core.validation.domain

import dev.buijs.rialto.core.diagnostics.Code
import dev.buijs.rialto.core.model.ColumnRef
import dev.buijs.rialto.core.model.Command
import dev.buijs.rialto.core.model.Keys
import dev.buijs.rialto.core.model.Property
import dev.buijs.rialto.core.model.Shape
import dev.buijs.rialto.core.model.ShapeProperty
import dev.buijs.rialto.core.model.TypeExpression
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer
import java.math.BigDecimal

/**
 * The rules of shapes:
 * - a constraint of a shape property applies to the property's type and does not weaken that of its source property
 *   (C5.4, D3.5, D3.8, `RIALTO-P014`); a `pattern` or `format` applies on top of the source's, so it never weakens it;
 * - a `command: create` shape covers each required property of its source, unless storage supplies it (D4.2,
 *   `RIALTO-P046`).
 */
internal class ShapeChecks(
    private val context: CheckContext,
) {
    private val contract = context.contract
    private val types = ContractTypes(contract)

    fun run() {
        contract.shapes.forEach { (name, shape) ->
            val source = types.propertiesOf(shape.source).orEmpty()
            shape.properties.forEach { (property, declaration) ->
                // A shape of an enum has no properties to narrow; its own were reported as references.
                val sourceProperty = source[property] ?: return@forEach
                constraints(sourceProperty, declaration, Pointer.of(Keys.SHAPES, name, Keys.PROPERTIES, property))
            }

            if (shape.command == Command.CREATE) {
                coverage(name, shape, source)
            }
        }
    }

    /** D3.5, D3.8: each constraint applies to the type of [source] and is at least as strict as its own. */
    private fun constraints(
        source: Property,
        shape: ShapeProperty,
        at: Pointer,
    ) {
        val type = source.typeExpression
        val scalar = types.scalarOf(type)?.name
        val text = scalar == TypeExpression.Scalar.STRING
        val number = scalar in TypeExpression.Scalar.NUMERIC
        // minItems and maxItems count the elements of a JSON array: a list or a set, not a map, which is an object.
        val array = type is TypeExpression.ListOf || type is TypeExpression.SetOf

        fun applies(
            key: String,
            value: Any?,
            fits: Boolean,
        ) {
            if (value != null && !fits) {
                error("'$key' does not apply to type '${source.type}'", at / key)
            }
        }

        applies("minLength", shape.minLength, text)
        applies("maxLength", shape.maxLength, text)
        applies("pattern", shape.pattern, text)
        applies("format", shape.format, text)
        applies("minimum", shape.minimum, number)
        applies("maximum", shape.maximum, number)
        applies("exclusiveMinimum", shape.exclusiveMinimum, number)
        applies("exclusiveMaximum", shape.exclusiveMaximum, number)
        applies("multipleOf", shape.multipleOf, number)
        applies("minItems", shape.minItems, array)
        applies("maxItems", shape.maxItems, array)
        applies("uniqueItems", shape.uniqueItems, type is TypeExpression.ListOf)
        weakens(source, shape, at)
    }

    /** D3.5: a lower bound of the shape is not below the source's, an upper bound not above it. */
    private fun weakens(
        source: Property,
        shape: ShapeProperty,
        at: Pointer,
    ) {
        fun check(
            key: String,
            weaker: Boolean,
        ) {
            if (weaker) {
                error("'$key' weakens the constraint of the source property", at / key)
            }
        }

        check(key = "minLength", weaker = below(shape.minLength, source.minLength))
        check(key = "maxLength", weaker = below(source.maxLength, shape.maxLength))
        check(key = "minItems", weaker = below(shape.minItems, source.minItems))
        check(key = "maxItems", weaker = below(source.maxItems, shape.maxItems))

        // A lower bound is weaker below the source's minimum, or at or below its exclusive minimum.
        check(
            key = "minimum",
            weaker = below(shape.minimum, source.minimum) || atOrBelow(shape.minimum, source.exclusiveMinimum),
        )
        check(
            key = "exclusiveMinimum",
            weaker =
                below(shape.exclusiveMinimum, source.minimum) ||
                    below(shape.exclusiveMinimum, source.exclusiveMinimum),
        )
        check(
            key = "maximum",
            weaker = below(source.maximum, shape.maximum) || atOrBelow(source.exclusiveMaximum, shape.maximum),
        )
        check(
            key = "exclusiveMaximum",
            weaker =
                below(source.maximum, shape.exclusiveMaximum) ||
                    below(source.exclusiveMaximum, shape.exclusiveMaximum),
        )

        val multiple = shape.multipleOf
        val of = source.multipleOf
        check(key = "multipleOf", weaker = if (multiple == null || of == null) false else !multipleOf(multiple, of))
    }

    private fun <T : Comparable<T>> below(
        lower: T?,
        upper: T?,
    ) = if (lower == null || upper == null) false else lower < upper

    private fun atOrBelow(
        lower: BigDecimal?,
        upper: BigDecimal?,
    ) = if (lower == null || upper == null) false else lower <= upper

    private fun multipleOf(
        value: BigDecimal,
        of: BigDecimal,
    ): Boolean = value.remainder(of).signum() == 0

    /**
     * D4.2: each required property of the source, not nullable and without a default, is declared by the shape or
     * supplied by storage: a count, a read-only reference or a scope column.
     */
    private fun coverage(
        name: String,
        shape: Shape,
        source: Map<String, Property>,
    ) {
        source
            .filter { (property, declaration) ->
                val required = !declaration.nullable && declaration.default == null
                required && property !in shape.properties
            }.keys
            .filterNot { suppliedByStorage(shape.source, it) }
            .forEach { property ->
                context.error(
                    code = Code.CREATE_COVERAGE,
                    message = "'$name' leaves the required property '$property' of '${shape.source}' uncovered",
                    pointer = Pointer.of(Keys.SHAPES, name, Keys.PROPERTIES).text,
                    hint = "Declare '$property' in the shape, with the role that supplies it",
                    requirement = "D4.2",
                )
            }
    }

    /**
     * Whether storage supplies [property] of [type]: a count, a read-only reference or a scope column (persistence).
     */
    private fun suppliedByStorage(
        type: String,
        property: String,
    ): Boolean {
        val storage = contract.storage[type] ?: return false
        val column = (storage.columns[property] as? ColumnRef.Plain)?.column
        val derived = property in storage.computed || storage.links[property]?.readOnly == true
        return derived || storage.scope.any { it.column == column }
    }

    private fun error(
        message: String,
        at: Pointer,
    ) = context.error(Code.SHAPE_CONSTRAINT, message, at.text, requirement = "D3.5")
}
