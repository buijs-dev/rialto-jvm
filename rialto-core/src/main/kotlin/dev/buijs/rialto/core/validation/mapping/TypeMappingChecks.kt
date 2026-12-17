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

import dev.buijs.rialto.core.diagnostics.Code
import dev.buijs.rialto.core.model.As
import dev.buijs.rialto.core.model.Mapping
import dev.buijs.rialto.core.model.Relation
import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.core.model.TypeExpression
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks that the values of each pair of one mapping entry correspond by their JSON form (M3.13, `RIALTO-P052`).
 *
 * The pairs are those of [MappingPair]. A pair with a converter in each direction the entry declares is not checked:
 * the converter converts. An enum is checked by [ValueMappingChecks] instead, and a side whose form is unknown, such
 * as a path a type does not declare, is not checked.
 */
internal class TypeMappingChecks(
    private val context: CheckContext,
    private val mapping: Mapping,
    private val source: MappingSide,
    private val target: MappingSide,
    private val at: Pointer,
) {
    private val contract = context.contract
    private val types = ContractTypes(contract)

    fun run() {
        MappingPair.of(contract, mapping, source, target, at).forEach { pair ->
            if (pair.flows.any { it.converter == null }) {
                check(pair)
            }
        }
    }

    private fun check(pair: MappingPair) {
        val input = formOf(source, pair.sourceName) ?: return
        val output = formOf(target, pair.name) ?: return
        if (!JsonForm.correspond(input, output)) {
            context.error(
                code = Code.TYPE_MAPPING,
                message =
                    "'${pair.name}' of ${target.reference} is ${JsonForm.describe(output)}, which does not " +
                        "correspond to ${JsonForm.describe(input)}, '${pair.sourceName}' of ${source.reference}",
                pointer = pair.pointer.text,
                hint = "Give both sides corresponding types, or let a converter or custom: true convert them",
                requirement = "M3.13",
            )
        }
    }

    /** Returns the form of [side] at [path], or null when the path does not resolve. */
    private fun formOf(
        side: MappingSide,
        path: String,
    ): JsonForm? =
        when (side) {
            is MappingSide.External -> {
                side.at(path)?.let { if (it.enum != null) JsonForm.Enumerated else JsonForm.Schema(it) }
            }
            is MappingSide.Internal -> {
                internalForm(side.reference, path)
            }
        }

    /** The form of the contract property at [path] of [reference]; a shape property by the form it is sent in. */
    private fun internalForm(
        reference: String,
        path: String,
    ): JsonForm? {
        val property = types.resolvePath(reference, path)?.property ?: return null
        val expression = TypeExpression.parse(property.type)!!
        val sent =
            when (
                contract.shapes[reference]
                    ?.properties
                    ?.get(path)
                    ?.asForm
            ) {
                As.IDENTITY -> Sent.IDENTITY
                As.COMMAND, As.VALUE -> Sent.VALUE
                // Both forms are only for a reference, whose mapping gives a `source` per form (L1.7, RIALTO-P032).
                else -> if (property.relation == Relation.REFERENCE) Sent.EITHER else Sent.VALUE
            }

        return form(expression, sent)
    }

    /** How a value of an entity is sent: as its identity, as the entity itself, or as either. */
    private enum class Sent { IDENTITY, VALUE, EITHER }

    /** The form of a value of [expression]; an entity as it is [sent]. */
    private fun form(
        expression: TypeExpression,
        sent: Sent,
    ): JsonForm =
        when (expression) {
            is TypeExpression.Scalar -> scalar(expression.name)
            is TypeExpression.Named -> named(expression.name, sent)
            is TypeExpression.ListOf -> JsonForm.ListOf(form(expression.element, sent))
            is TypeExpression.SetOf -> JsonForm.ListOf(form(expression.element, sent))
            is TypeExpression.MapOf -> JsonForm.MapOf(form(expression.value, sent))
        }

    private fun scalar(name: String): JsonForm =
        if (name == TypeExpression.Scalar.JSON) JsonForm.Anything else JsonForm.Scalar(name)

    private fun named(
        name: String,
        sent: Sent,
    ): JsonForm =
        when (val type = contract.types.getValue(name)) {
            is TypeDecl.Enum -> JsonForm.Enumerated
            is TypeDecl.Value -> type.wraps?.let { form(TypeExpression.parse(it)!!, Sent.VALUE) } ?: JsonForm.Composite
            is TypeDecl.Entity -> entity(type, sent)
            is TypeDecl.Union -> union(type, sent)
            else -> JsonForm.Composite
        }

    private fun entity(
        entity: TypeDecl.Entity,
        sent: Sent,
    ): JsonForm =
        when (sent) {
            Sent.VALUE -> JsonForm.Composite
            Sent.IDENTITY -> identity(entity)
            Sent.EITHER -> JsonForm.Reference(identity(entity))
        }

    /** A union is sent as its entity variants are, which share one identity type (D2.6); else as an object. */
    private fun union(
        union: TypeDecl.Union,
        sent: Sent,
    ): JsonForm {
        val entity =
            union.variants.values
                .map(
                    contract.types::getValue,
                ).filterIsInstance<TypeDecl.Entity>()
                .firstOrNull()
        return entity?.let { entity(it, sent) } ?: JsonForm.Composite
    }

    /** The form of the identity of [entity]: of its one identity property, or an object for a composite identity. */
    private fun identity(entity: TypeDecl.Entity): JsonForm {
        val property = entity.identity.singleOrNull()?.let(entity.properties::getValue) ?: return JsonForm.Composite
        return form(TypeExpression.parse(property.type)!!, Sent.VALUE)
    }
}
