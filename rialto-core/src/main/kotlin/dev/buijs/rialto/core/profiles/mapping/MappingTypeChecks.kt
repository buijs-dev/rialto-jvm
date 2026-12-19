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

import dev.buijs.rialto.core.api.diagnostics.Code
import dev.buijs.rialto.core.api.model.Property
import dev.buijs.rialto.core.api.model.PropertyRelation
import dev.buijs.rialto.core.api.model.ShapeAs
import dev.buijs.rialto.core.api.model.ShapeProperty
import dev.buijs.rialto.core.api.model.TypeDecl
import dev.buijs.rialto.core.api.model.TypeExpression
import dev.buijs.rialto.core.api.sources.Schema
import dev.buijs.rialto.core.model.ContractValues
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes

/**
 * Checks that the values of each pair of one mapping entry correspond by their JSON form (M3.13, `RIALTO-P052`).
 *
 * The pairs are those of [MappingPair]. A pair with a converter in each direction the entry declares is not checked:
 * the converter converts. An enum is checked by [MappingValueChecks] instead, and a side whose form is unknown, such
 * as a path a type does not declare, is not checked.
 *
 * Between a contract type and a schema, a value object, entity, projection or union that corresponds to an object
 * maps through a mapping of its own (M3.13, M4.1): the schema is a `$ref` to one that an entry maps with it, in each
 * direction of the pair without a converter.
 */
internal class MappingTypeChecks(
    private val context: CheckContext,
    entry: MappingEntry,
    private val own: MappingOwnEntries,
    private val pairs: List<MappingPair>,
) {
    private val source = entry.source
    private val target = entry.target
    private val contract = context.contract
    private val types = ContractTypes(contract)

    fun run() {
        pairs.forEach { pair ->
            if (pair.flows.any { it.converter == null }) {
                check(pair)
            }
        }
    }

    private fun check(pair: MappingPair) {
        val input = formOf(MappingEnd(source, pair.sourceName)) ?: return
        val output = formOf(MappingEnd(target, pair.name)) ?: return
        if (!MappingJsonForm.correspond(input, output)) {
            context.error(
                code = Code.TYPE_MAPPING,
                message =
                    "'${pair.name}' of ${target.reference} is ${MappingJsonForm.describe(output)}, which does not " +
                        "correspond to ${MappingJsonForm.describe(input)}, '${pair.sourceName}' of ${source.reference}",
                pointer = pair.pointer.text,
                hint = "Give both sides corresponding types, or let a converter or custom: true convert them",
                requirement = "M3.13",
            )
        } else if (!MappingJsonForm.byIdentity(input, output)) {
            // A reference that is sent as its entity, not as its identity, maps as that entity.
            ownMappings(pair)
        }
    }

    /** Returns the form of the values at [end], or null when its path does not resolve. */
    private fun formOf(end: MappingEnd): MappingJsonForm? =
        when (val side = end.side) {
            is MappingSide.External -> {
                side.at(end.path)?.let {
                    if (it.enum != null) {
                        MappingJsonForm.Enumerated
                    } else {
                        MappingJsonForm.OfSchema(it)
                    }
                }
            }
            is MappingSide.Internal -> {
                internalForm(end)
            }
        }

    /** The form of the contract property at [end]; a shape property by the form it is sent in. */
    private fun internalForm(end: MappingEnd): MappingJsonForm? {
        val property = types.resolvePath(end.side.reference, end.path)?.property ?: return null
        return form(TypeExpression.parse(property.type)!!, sent(end, property))
    }

    /** How the [property] at [end] is sent: by the form of a shape property, else a reference as either form. */
    private fun sent(
        end: MappingEnd,
        property: Property,
    ): Sent =
        when (shapeProperty(end)?.asForm) {
            ShapeAs.IDENTITY -> Sent.IDENTITY
            ShapeAs.COMMAND, ShapeAs.VALUE -> Sent.VALUE
            // Both forms are only for a reference, whose mapping gives a `source` per form (L1.7, RIALTO-P032).
            else -> if (property.relation == PropertyRelation.REFERENCE) Sent.EITHER else Sent.VALUE
        }

    /** The property of a shape at [end], or null when its side is no shape. */
    private fun shapeProperty(end: MappingEnd): ShapeProperty? =
        contract.shapes[end.side.reference]?.properties?.get(end.path)

    /** Where the values of a pair are: the value itself, the elements of a list or set, or the values of a map. */
    private enum class Place { VALUE, ELEMENTS, MAP_VALUES }

    /**
     * Checks that a value of [pair] that maps only through a mapping of its own has one, in each direction of the pair
     * without a converter (M3.13, M4.1). Between a contract type and a schema, that is a value object, entity,
     * projection or union; between two contract types, two such types; between two schemas, two of which one has
     * properties. The same type, or the same schema, passes as it is.
     */
    private fun ownMappings(pair: MappingPair) {
        val (sourceOwn, targetOwn) = ownEnds(pair) ?: return
        pair.flows.filter { it.converter == null }.forEach { flow ->
            val (from, to) =
                if (flow.direction == ContractValues.TO_TARGET) {
                    sourceOwn to targetOwn
                } else {
                    targetOwn to sourceOwn
                }

            if (!own.maps(from, to)) {
                context.error(
                    code = Code.TYPE_MAPPING,
                    message = "No mapping maps $from toward $to, as '${pair.name}' of ${target.reference} needs",
                    pointer = pair.pointer.text,
                    hint = "Map $from with $to in this direction",
                    requirement = "M4.1",
                )
            }
        }
    }

    /**
     * Returns the ends of [pair] in a mapping of its own, of its source and of its target, when it maps through one;
     * null when it does not, or when an end cannot have one, which [unnamed] reports.
     */
    private fun ownEnds(pair: MappingPair): Pair<MappingOwnEntries.End, MappingOwnEntries.End>? {
        val (source, target) = heldEnds(pair) ?: return null
        if (!needsOwn(source, target)) {
            return null
        }

        val sourceOwn = ownEnd(source)
        val targetOwn = ownEnd(target)
        if (sourceOwn == null || targetOwn == null) {
            unnamed(listOf(source to sourceOwn, target to targetOwn), pair)
            return null
        }

        // The same type, or the same schema, passes as it is.
        return (sourceOwn to targetOwn).takeIf { sourceOwn != targetOwn }
    }

    /** Returns the source and the target end of [pair], at their place; null for a property mapped onto itself. */
    private fun heldEnds(pair: MappingPair): Pair<Held, Held>? {
        val first = pair.flows.first()
        val toTarget = first.direction == ContractValues.TO_TARGET
        val sourceEnd = if (toTarget) first.input else first.output
        val targetEnd = if (toTarget) first.output else first.input
        // A property mapped onto itself, by a side mapped onto itself, is the same value.
        if (sourceEnd.side.reference == targetEnd.side.reference && sourceEnd.path == targetEnd.path) {
            return null
        }

        val place = placeOf(sourceEnd) ?: placeOf(targetEnd) ?: schemaPlace(sourceEnd, targetEnd)
        return held(sourceEnd, place) to held(targetEnd, place)
    }

    /** The place of a contract end, by its type; null for a schema, whose place follows from the other end. */
    private fun placeOf(end: MappingEnd): Place? =
        when (end.side) {
            is MappingSide.Internal -> {
                when (expressionOf(end)) {
                    is TypeExpression.ListOf, is TypeExpression.SetOf -> Place.ELEMENTS
                    is TypeExpression.MapOf -> Place.MAP_VALUES
                    else -> Place.VALUE
                }
            }
            is MappingSide.External -> {
                null
            }
        }

    /** The place of a pair of two schemas: the items of two arrays, the values of two maps, or else the values. */
    private fun schemaPlace(
        source: MappingEnd,
        target: MappingEnd,
    ): Place {
        val schemas = listOf(source, target).map(::schemaOf)
        return when {
            schemas.all { ARRAY in it.types.orEmpty() } -> Place.ELEMENTS
            schemas.all { it.properties.isEmpty() && it.additionalProperties != null } -> Place.MAP_VALUES
            else -> Place.VALUE
        }
    }

    private fun held(
        end: MappingEnd,
        place: Place,
    ): Held =
        when (end.side) {
            is MappingSide.Internal -> {
                Held(end, place, ownTypeOf(end), null)
            }
            is MappingSide.External -> {
                val schema = schemaOf(end)
                val placed =
                    when (place) {
                        Place.VALUE -> schema
                        Place.ELEMENTS -> schema.items
                        Place.MAP_VALUES -> schema.additionalProperties
                    }

                Held(end, place, null, placed)
            }
        }

    /**
     * Whether the pair of [source] and [target] maps through a mapping of its own: when each contract end holds a type
     * that does, or, between two schemas, when one of them has properties.
     */
    private fun needsOwn(
        source: Held,
        target: Held,
    ): Boolean {
        val ends = listOf(source, target)
        val contract = ends.filter { it.end.side is MappingSide.Internal }
        return if (contract.isEmpty()) {
            ends.any {
                it.schema
                    ?.properties
                    .orEmpty()
                    .isNotEmpty()
            }
        } else {
            contract.none { it.name == null }
        }
    }

    /**
     * Returns the end of [held] in a mapping of its own: its type or shape, or the schema its `$ref` points at; null
     * for a schema that is no `$ref`, or that a collection does not declare, which cannot have one (K1.13).
     */
    private fun ownEnd(held: Held): MappingOwnEntries.End? =
        when (val side = held.end.side) {
            is MappingSide.Internal -> MappingOwnEntries.End.Contract(held.name!!)
            is MappingSide.External -> held.schema?.named?.let { MappingOwnEntries.schema(side, it) }
        }

    /**
     * Reports, once per [pair], the ends without a mapping of their own: each of [ends] whose own end is null, a schema
     * at the place of the pair that is no `$ref` or is missing.
     */
    private fun unnamed(
        ends: List<Pair<Held, MappingOwnEntries.End?>>,
        pair: MappingPair,
    ) {
        val missing = ends.filter { it.second == null }.map { it.first }
        val held = missing.first()
        val other = ends.map { it.first }.first { it !== held }
        val both = missing.size == ends.size
        val message =
            if (both) {
                "${describe(held)} and ${describe(other)} map with each other only through a mapping of their own, " +
                    "but neither has a schema that is a \$ref to a schema"
            } else {
                "${describe(held)} maps with ${partner(other)} only through a mapping of its own, but ${missing(held)}"
            }

        context.error(
            code = Code.TYPE_MAPPING,
            message = message,
            pointer = pair.pointer.text,
            hint =
                if (both) {
                    "Name both schemas under components/schemas and map them with each other"
                } else {
                    "Name the schema under components/schemas and map it with ${partner(other)}"
                },
            requirement = "M3.13",
        )
    }

    private fun describe(held: Held): String = "'${held.end.path}' of ${held.end.side.reference}"

    /** How a diagnostic names what [other] maps with: its type or shape, or its schema. */
    private fun partner(other: Held): String = other.name ?: "the schema of ${describe(other)}"

    /** Why the schema of [held] cannot have a mapping of its own: at its place there is none, or it is no `$ref`. */
    private fun missing(held: Held): String =
        when (held.place) {
            Place.VALUE -> "its schema is no \$ref to a schema"
            Place.ELEMENTS -> lacking(held, "items")
            Place.MAP_VALUES -> lacking(held, "additionalProperties")
        }

    /** Why a collection of [held] cannot have a mapping of its own: it declares no [keyword], or that is no `$ref`. */
    private fun lacking(
        held: Held,
        keyword: String,
    ): String = if (held.schema == null) "it declares no $keyword" else "its $keyword are no \$ref to a schema"

    private fun schemaOf(end: MappingEnd): Schema = (end.side as MappingSide.External).at(end.path)!!

    private fun expressionOf(end: MappingEnd): TypeExpression =
        TypeExpression.parse(types.resolvePath(end.side.reference, end.path)!!.property.type)!!

    /**
     * Returns the type or shape that the contract [end] holds, below a list, set or map, when it maps through a mapping
     * of its own; null when it does not. An entity does when it is sent as itself, also as a reference whose identity
     * does not correspond (see [check]), and as the shape of its command when it is sent as a command.
     */
    private fun ownTypeOf(end: MappingEnd): String? {
        val property = types.resolvePath(end.side.reference, end.path)!!.property
        val sent = sent(end, property)
        val shape = shapeProperty(end)?.shape
        // A scalar maps by the table of M3.13; a contract has no collection of collections (`RIALTO-K006`).
        return when (val expression = expressionOf(end)) {
            is TypeExpression.ListOf -> expression.element
            is TypeExpression.SetOf -> expression.element
            is TypeExpression.MapOf -> expression.value
            else -> expression
        }.let { (it as? TypeExpression.Named)?.let { named -> ownType(named.name, sentAs(named.name, sent), shape) } }
    }

    /** Returns the type or shape a value of the type [name] maps with through a mapping of its own; null for none. */
    private fun ownType(
        name: String,
        sent: Sent,
        shape: String?,
    ): String? =
        when (val type = contract.types.getValue(name)) {
            is TypeDecl.Enum -> null
            is TypeDecl.Value -> name.takeIf { type.wraps == null }
            is TypeDecl.Projection -> name
            is TypeDecl.Entity -> ownEntity(name, sent, shape)
            is TypeDecl.Union -> if (entityBehind(name) != null) ownEntity(name, sent, shape) else name
        }

    /** An entity sent as itself maps as itself, or as the [shape] of its command; as its identity it has none. */
    private fun ownEntity(
        name: String,
        sent: Sent,
        shape: String?,
    ): String? = if (sent == Sent.IDENTITY) null else shape ?: name

    /** The entity of the type [name]: the entity itself, or the first entity variant of a union; null for none. */
    private fun entityBehind(name: String): TypeDecl.Entity? =
        when (val type = contract.types.getValue(name)) {
            is TypeDecl.Entity -> {
                type
            }
            is TypeDecl.Union -> {
                type.variants.values
                    .map(contract.types::getValue)
                    .filterIsInstance<TypeDecl.Entity>()
                    .firstOrNull()
            }
            else -> {
                null
            }
        }

    /**
     * How a value of the type [name] is sent when [sent] says so: an identity of more than one property is an object,
     * which maps through a mapping of its own with the entity, as the entity itself (M3.13, M4.1).
     */
    private fun sentAs(
        name: String,
        sent: Sent,
    ): Sent = if (sent != Sent.VALUE && composite(name)) Sent.VALUE else sent

    private fun composite(name: String): Boolean = (entityBehind(name)?.identity?.size ?: 0) > 1

    /** How a value of an entity is sent: as its identity, as the entity itself, or as either. */
    private enum class Sent { IDENTITY, VALUE, EITHER }

    /** The form of a value of [expression]; an entity as it is [sent]. */
    private fun form(
        expression: TypeExpression,
        sent: Sent,
    ): MappingJsonForm =
        when (expression) {
            is TypeExpression.Scalar -> scalar(expression.name)
            is TypeExpression.Named -> named(expression.name, sent)
            is TypeExpression.ListOf -> MappingJsonForm.ListOf(form(expression.element, sent))
            is TypeExpression.SetOf -> MappingJsonForm.ListOf(form(expression.element, sent))
            is TypeExpression.MapOf -> MappingJsonForm.MapOf(form(expression.value, sent))
        }

    private fun scalar(name: String): MappingJsonForm =
        if (name == TypeExpression.Scalar.JSON) MappingJsonForm.Anything else MappingJsonForm.Scalar(name)

    private fun named(
        name: String,
        sent: Sent,
    ): MappingJsonForm =
        when (val type = contract.types.getValue(name)) {
            is TypeDecl.Enum -> {
                MappingJsonForm.Enumerated
            }
            is TypeDecl.Value -> {
                type.wraps?.let { form(TypeExpression.parse(it)!!, Sent.VALUE) }
                    ?: MappingJsonForm.Composite
            }
            is TypeDecl.Entity -> {
                entity(name, type, sentAs(name, sent))
            }
            is TypeDecl.Union -> {
                union(name, sentAs(name, sent))
            }
            else -> {
                MappingJsonForm.Composite
            }
        }

    /** The form of a value of the entity [name], as it is [sent]. */
    private fun entity(
        name: String,
        entity: TypeDecl.Entity,
        sent: Sent,
    ): MappingJsonForm =
        when (sent) {
            Sent.VALUE -> MappingJsonForm.Composite
            Sent.IDENTITY -> identity(entity)
            Sent.EITHER -> MappingJsonForm.Reference(name, identity(entity))
        }

    /** A union is sent as its entity variants are, which share one identity type (D2.6); else as an object. */
    private fun union(
        name: String,
        sent: Sent,
    ): MappingJsonForm = entityBehind(name)?.let { entity(name, it, sent) } ?: MappingJsonForm.Composite

    /** The form of the identity of [entity], of one property: a composite identity is sent as the entity ([sentAs]). */
    private fun identity(entity: TypeDecl.Entity): MappingJsonForm {
        val property = entity.properties.getValue(entity.identity.single())
        return form(TypeExpression.parse(property.type)!!, Sent.VALUE)
    }

    /**
     * One end of a pair, at its [Place]: the contract type or shape [name] that maps through a mapping of its own, null
     * when it maps without one, or the [schema], null when there is none.
     */
    private class Held(
        val end: MappingEnd,
        val place: Place,
        val name: String?,
        val schema: Schema?,
    )

    private companion object {
        const val ARRAY = "array"
    }
}
