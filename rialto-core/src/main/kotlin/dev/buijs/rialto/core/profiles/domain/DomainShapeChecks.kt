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

package dev.buijs.rialto.core.profiles.domain

import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.Shape
import dev.buijs.rialto.core.model.api.ShapeCommand
import dev.buijs.rialto.core.model.api.ShapeProperty
import dev.buijs.rialto.core.model.api.StorageColumn
import dev.buijs.rialto.core.model.api.TypeExpression
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer
import java.math.BigDecimal

/**
 * Checks the rules of shapes.
 *
 * **Constraints.** A constraint of a shape property must apply to the type of its source property. It must not weaken
 * the constraint of that property (C5.4, D3.5, D3.8, `RIALTO-P014`). A `pattern` or `format` applies on top of that of
 * the source, so it never weakens it.
 *
 * **Bounds.** The bounds of a shape property and its source property must together admit a value (`RIALTO-P047`).
 * [DomainContradictionChecks] checks this.
 *
 * **Coverage.** A `command: create` shape must cover each required property of its source, unless storage supplies the
 * property (D4.2, `RIALTO-P046`).
 */
internal class DomainShapeChecks(
    private val context: CheckContext,
) {
    private val contract = context.contract
    private val types = ContractTypes(contract)
    private val contradictions = DomainContradictionChecks(context)

    fun run() {
        contract.shapes.forEach { (name, shape) ->
            val source = types.knownPropertiesOf(shape.source)
            shape.properties.forEach { (property, declaration) ->
                // The checks of the format resolved each property of a shape on its source (K1.2).
                val at = Pointer.of(ContractKeys.SHAPES, name, ContractKeys.PROPERTIES, property)
                constraints(source.getValue(property), declaration, at)
                contradictions.check(property, declaration, source.getValue(property), at)
            }

            if (shape.command == ShapeCommand.CREATE) {
                coverage(name, shape, source)
            }
        }
    }

    /**
     * Checks that each constraint of [shape] applies to the type of [source] and is at least as strict (D3.5, D3.8).
     *
     * Every problem is reported with requirement D3.5, also a problem with `uniqueItems`.
     */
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

        applies(ContractKeys.MIN_LENGTH, shape.minLength, text)
        applies(ContractKeys.MAX_LENGTH, shape.maxLength, text)
        applies(ContractKeys.PATTERN, shape.pattern, text)
        applies(ContractKeys.FORMAT, shape.format, text)
        applies(ContractKeys.MINIMUM, shape.minimum, number)
        applies(ContractKeys.MAXIMUM, shape.maximum, number)
        applies(ContractKeys.EXCLUSIVE_MINIMUM, shape.exclusiveMinimum, number)
        applies(ContractKeys.EXCLUSIVE_MAXIMUM, shape.exclusiveMaximum, number)
        applies(ContractKeys.MULTIPLE_OF, shape.multipleOf, number)
        applies(ContractKeys.MIN_ITEMS, shape.minItems, array)
        applies(ContractKeys.MAX_ITEMS, shape.maxItems, array)
        applies(ContractKeys.UNIQUE_ITEMS, shape.uniqueItems, type is TypeExpression.ListOf)
        weakens(source, shape, at)
    }

    /**
     * Checks that no constraint of the shape is weaker than that of the source (D3.5).
     *
     * A lower bound must not be below that of the source, and an upper bound must not be above it. An inclusive bound
     * must also differ from an exclusive bound of the source, because it would admit the value that the source
     * excludes.
     *
     * A `multipleOf` must be a multiple of that of the source.
     */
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

        check(key = ContractKeys.MIN_LENGTH, weaker = below(shape.minLength, source.minLength))
        check(key = ContractKeys.MAX_LENGTH, weaker = below(source.maxLength, shape.maxLength))
        check(key = ContractKeys.MIN_ITEMS, weaker = below(shape.minItems, source.minItems))
        check(key = ContractKeys.MAX_ITEMS, weaker = below(source.maxItems, shape.maxItems))

        // A lower bound is weaker below the source's minimum, or at or below its exclusive minimum.
        check(
            key = ContractKeys.MINIMUM,
            weaker = below(shape.minimum, source.minimum) || atOrBelow(shape.minimum, source.exclusiveMinimum),
        )
        check(
            key = ContractKeys.EXCLUSIVE_MINIMUM,
            weaker =
                below(shape.exclusiveMinimum, source.minimum) ||
                    below(shape.exclusiveMinimum, source.exclusiveMinimum),
        )
        check(
            key = ContractKeys.MAXIMUM,
            weaker = below(source.maximum, shape.maximum) || atOrBelow(source.exclusiveMaximum, shape.maximum),
        )
        check(
            key = ContractKeys.EXCLUSIVE_MAXIMUM,
            weaker =
                below(source.maximum, shape.exclusiveMaximum) ||
                    below(source.exclusiveMaximum, shape.exclusiveMaximum),
        )

        val multiple = shape.multipleOf
        val of = source.multipleOf
        check(
            key = ContractKeys.MULTIPLE_OF,
            weaker =
                if (multiple == null || of == null) {
                    false
                } else {
                    !multiple.isMultipleOf(of)
                },
        )
    }

    private fun <T : Comparable<T>> below(
        lower: T?,
        upper: T?,
    ) = if (lower == null || upper == null) false else lower < upper

    private fun atOrBelow(
        lower: BigDecimal?,
        upper: BigDecimal?,
    ) = if (lower == null || upper == null) false else lower <= upper

    /**
     * Checks that a create shape covers each required property of its source (D4.2).
     *
     * A property is required when it is not nullable and has no default. The shape covers it by declaring it. A
     * property that storage supplies need not be declared, see [suppliedByStorage].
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
                    pointer = Pointer.of(ContractKeys.SHAPES, name, ContractKeys.PROPERTIES).text,
                    hint = "Declare '$property' in the shape, with the role that supplies it",
                    requirement = "D4.2",
                )
            }
    }

    /**
     * Checks whether storage supplies [property] of [type].
     *
     * Storage supplies a count, a read-only link and a property in a scope column.
     */
    private fun suppliedByStorage(
        type: String,
        property: String,
    ): Boolean {
        val storage = contract.storage[type] ?: return false
        val column = (storage.columns[property] as? StorageColumn.Plain)?.column
        val derived = property in storage.computed || storage.links[property]?.readOnly == true
        return derived || storage.scope.any { it.column == column }
    }

    private fun error(
        message: String,
        at: Pointer,
    ) = context.error(Code.SHAPE_CONSTRAINT, message, at.text, requirement = "D3.5")
}
