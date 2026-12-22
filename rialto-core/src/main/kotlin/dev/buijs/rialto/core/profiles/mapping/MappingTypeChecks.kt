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
import dev.buijs.rialto.core.profiles.domain.DomainIdentities
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes

/**
 * Checks that the values of each pair of one mapping entry correspond by their JSON form (M3.13, `RIALTO-P052`).
 *
 * **Pairs.** The pairs are those of [MappingPair]. A pair is not checked when it has a converter in each direction that
 * the entry declares, because the converter does the work. [MappingValueChecks] checks which members of two enums
 * correspond.
 *
 * **Unknown forms.** A pair is not checked either when the form of one side is unknown. The path may not exist in the
 * type, or an identity may not resolve.
 *
 * **Nested values.** A value object, entity, projection or union needs a mapping of its own (M4.1). Toward a schema,
 * this means that the schema is a `$ref` to a schema that another entry maps with the type. That entry must cover each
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
    private val identities = DomainIdentities(contract)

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

    /**
     * Returns the form of the values at [end], or null when it cannot be resolved.
     *
     * This happens when the path does not exist, or when the identity of an entity does not resolve.
     */
    private fun formOf(end: MappingEnd): MappingJsonForm? =
        when (val side = end.side) {
            is MappingSide.External -> {
                side.at(end.path)?.let {
                    // A schema with `enum` and another type, such as integer, has the form of that type.
                    if (it.enum != null && it.types == TEXT) {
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

    /** Returns the form in which the contract property at [end] is sent, or null when it cannot be resolved. */
    private fun internalForm(end: MappingEnd): MappingJsonForm? {
        val property = types.resolvePath(end.side.reference, end.path)?.property ?: return null
        return form(TypeExpression.parse(property.type)!!, sent(end, property))
    }

    /**
     * Returns how the [property] at [end] is sent.
     *
     * A shape property declares this with `as`. Any other reference may be sent as its identity or as the entity.
     */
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

    /** Returns the shape property at [end], or null when the side is not a shape. */
    private fun shapeProperty(end: MappingEnd): ShapeProperty? =
        contract.shapes[end.side.reference]?.properties?.get(end.path)

    /**
     * The place of the values that a pair compares.
     *
     * This is the value itself, the elements of a list or set, or the values of a map.
     */
    private enum class Place { VALUE, ELEMENTS, MAP_VALUES }

    /**
     * Checks that the values of [pair] have a mapping of their own when they need one (M3.13, M4.1).
     *
     * The mapping must exist in each direction of the pair without a converter. The need depends on the two sides:
     * - Between a contract type and a schema, the type is a value object, entity, projection or union.
     * - Between two contract types, both are such types.
     * - Between two schemas, at least one of them has properties.
     *
     * Two values of the same type or the same schema need no mapping, because the value passes unchanged.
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
     * Returns the source and target that a mapping of their own must connect for [pair].
     *
     * The result is null when the pair needs no such mapping. It is also null when a schema cannot have one, which
     * [unnamed] reports.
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

    /** Returns the source and target of [pair] at their place, or null for a property that is mapped onto itself. */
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

    /**
     * Returns the place of the values at a contract [end], based on its type.
     *
     * The result is null for a schema, because the other end then decides the place.
     */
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

    /**
     * Returns the place of the values in a pair of two schemas.
     *
     * Two arrays are compared by their items and two maps by their values. In all other cases the values themselves are
     * compared.
     */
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
     * Returns whether the pair of [source] and [target] needs a mapping of its own.
     *
     * With a contract type on either side, every contract end must hold a type that maps through its own mapping.
     * Between two schemas, it is enough that one of them has properties.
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
     * Returns how a mapping of its own refers to [held].
     *
     * For the contract this is the type or shape, and for a document the schema that the `$ref` points at. The result
     * is null for a schema without a `$ref`, or when a collection declares no schema for its content. Such a schema
     * cannot have a mapping of its own (K1.13).
     */
    private fun ownEnd(held: Held): MappingOwnEntries.End? =
        when (val side = held.end.side) {
            is MappingSide.Internal -> MappingOwnEntries.End.Contract(held.name!!)
            is MappingSide.External -> held.schema?.named?.let { MappingOwnEntries.schema(side, it) }
        }

    /**
     * Reports the schemas of [pair] that cannot have a mapping of their own, in a single finding.
     *
     * These are the entries of [ends] whose second value is null. The schema is missing at the place of the pair, or it
     * is not a `$ref`.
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

    /** Returns how a finding names [other] as a partner, by its type or shape, or else by its schema. */
    private fun partner(other: Held): String = other.name ?: "the schema of ${describe(other)}"

    /** Returns why the schema of [held] cannot have a mapping of its own, as text for a finding. */
    private fun missing(held: Held): String =
        when (held.place) {
            Place.VALUE -> "its schema is no \$ref to a schema"
            Place.ELEMENTS -> lacking(held, "items")
            Place.MAP_VALUES -> lacking(held, "additionalProperties")
        }

    /**
     * Returns why the content of the collection [held] cannot have a mapping of its own.
     *
     * The collection does not declare [keyword], or the schema under [keyword] is not a `$ref`.
     */
    private fun lacking(
        held: Held,
        keyword: String,
    ): String = if (held.schema == null) "it declares no $keyword" else "its $keyword are no \$ref to a schema"

    private fun schemaOf(end: MappingEnd): Schema = (end.side as MappingSide.External).at(end.path)!!

    private fun expressionOf(end: MappingEnd): TypeExpression =
        TypeExpression.parse(types.resolvePath(end.side.reference, end.path)!!.property.type)!!

    /**
     * Returns the type or shape at the contract [end] that needs a mapping of its own.
     *
     * The result is null when there is none. For a list, set or map, the type of the elements or values counts.
     *
     * An entity counts when it can be sent as the entity itself. This includes a reference whose identity does not
     * correspond to the other side (see [check]). An entity that can be sent as a command counts as the shape of that
     * command.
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

    /**
     * Returns the type or shape by which a value of the type [name] is mapped on its own.
     *
     * The result is null for an enum, a wrapper, and an entity that is sent as its identity.
     */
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

    /**
     * Returns the [shape] of the command for an entity, or the entity [name] when there is no shape.
     *
     * The result is null for an entity that is sent as its identity, because an identity needs no mapping of its own.
     */
    private fun ownEntity(
        name: String,
        sent: Sent,
        shape: String?,
    ): String? = if (sent == Sent.IDENTITY) null else shape ?: name

    /** Returns the entity [name], or the first entity variant when [name] is a union. Other types give null. */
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
     * Returns how a value of the type [name] is really sent, given the declared form [sent].
     *
     * An identity of more than one property is an object. It needs a mapping of its own with the entity, so it is
     * treated as the entity itself (M3.13, M4.1).
     */
    private fun sentAs(
        name: String,
        sent: Sent,
    ): Sent = if (sent != Sent.VALUE && composite(name)) Sent.VALUE else sent

    private fun composite(name: String): Boolean = (entityBehind(name)?.identity?.size ?: 0) > 1

    /** The way an entity is sent, which is as its identity, as the entity itself, or as either. */
    private enum class Sent { IDENTITY, VALUE, EITHER }

    /**
     * Returns the form of a value of [expression], where an entity is sent as [sent].
     *
     * The result is null when the form depends on an identity that does not resolve.
     */
    private fun form(
        expression: TypeExpression,
        sent: Sent,
    ): MappingJsonForm? =
        when (expression) {
            is TypeExpression.Scalar -> scalar(expression.name)
            is TypeExpression.Named -> named(expression.name, sent)
            is TypeExpression.ListOf -> form(expression.element, sent)?.let(MappingJsonForm::ListOf)
            is TypeExpression.SetOf -> form(expression.element, sent)?.let(MappingJsonForm::ListOf)
            is TypeExpression.MapOf -> form(expression.value, sent)?.let(MappingJsonForm::MapOf)
        }

    private fun scalar(name: String): MappingJsonForm =
        if (name == TypeExpression.Scalar.JSON) MappingJsonForm.Anything else MappingJsonForm.Scalar(name)

    private fun named(
        name: String,
        sent: Sent,
    ): MappingJsonForm? =
        when (val type = contract.types.getValue(name)) {
            is TypeDecl.Enum -> {
                MappingJsonForm.Enumerated
            }
            is TypeDecl.Value -> {
                val wraps = type.wraps
                if (wraps == null) {
                    MappingJsonForm.Composite
                } else {
                    form(TypeExpression.parse(wraps)!!, Sent.VALUE)
                }
            }
            is TypeDecl.Entity -> {
                entity(name, sentAs(name, sent))
            }
            is TypeDecl.Union -> {
                // Its entity variants share one identity type (D2.6); without any, it is an object.
                if (entityBehind(name) == null) {
                    MappingJsonForm.Composite
                } else {
                    entity(name, sentAs(name, sent))
                }
            }
            else -> {
                MappingJsonForm.Composite
            }
        }

    /** Returns the form of the entity [name], or of a union of entities, when it is sent as [sent]. */
    private fun entity(
        name: String,
        sent: Sent,
    ): MappingJsonForm? =
        when (sent) {
            Sent.VALUE -> MappingJsonForm.Composite
            Sent.IDENTITY -> identity(name)
            Sent.EITHER -> identity(name)?.let { MappingJsonForm.Reference(name, it) }
        }

    /**
     * Returns the form of the identity of [name], which consists of one property.
     *
     * An identity of more properties does not get here, because [sentAs] treats it as the entity. When the identity is
     * itself a reference, its form is that of the identity it refers to, and so on.
     *
     * The result is null when an identity does not resolve, which `RIALTO-P001` reports.
     */
    private fun identity(name: String): MappingJsonForm? {
        val property = identities.of(name)!!.firstNotNullOfOrNull { it.values.singleOrNull() } ?: return null
        val sent = if (property.relation == PropertyRelation.REFERENCE) Sent.IDENTITY else Sent.VALUE
        return form(TypeExpression.parse(property.type)!!, sent)
    }

    /**
     * One end of a pair, with what it holds at its [place].
     *
     * @property name the contract type or shape that needs a mapping of its own, or null when there is none
     * @property schema the schema at the [place], or null for a contract end or when the document declares none
     */
    private class Held(
        val end: MappingEnd,
        val place: Place,
        val name: String?,
        val schema: Schema?,
    )

    private companion object {
        const val ARRAY = "array"

        /** The value of [Schema.types] for a schema that only admits strings. */
        val TEXT = setOf("string")
    }
}
