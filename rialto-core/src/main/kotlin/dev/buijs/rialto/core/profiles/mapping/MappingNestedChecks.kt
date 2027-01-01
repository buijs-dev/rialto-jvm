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

import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.model.api.MappingDirection
import dev.buijs.rialto.core.model.api.TypeExpression
import dev.buijs.rialto.core.sources.api.Schema
import dev.buijs.rialto.core.utilities.orBug
import dev.buijs.rialto.core.validation.CheckContext

/**
 * Checks that nested composite values of a pair have a mapping of their own (M3.13, M4.1, `RIALTO-P052`).
 *
 * The mapping must exist in each direction of the pair without a converter. The need depends on the two sides:
 * - Between a contract type and a schema, the type is a value object, entity, projection or union.
 * - Between two contract types, both are such types.
 * - Between two schemas, at least one of them has properties.
 *
 * Two values of the same type or the same schema need no mapping, because the value passes unchanged.
 */
internal class MappingNestedChecks(
    private val context: CheckContext,
    private val target: MappingSide,
    private val ownEntries: MappingOwnEntries,
    private val contractForm: MappingContractForm,
) {
    /**
     * One end of a pair, with what it holds at its [place].
     *
     * @property contractTypes the contract types and shapes of which one needs a mapping of its own, or none
     * @property schema the schema at the [place], or null for a contract end or when the document declares none
     * @property holdsNoValueButNull whether the document admits no value other than null here
     */
    private class NestedEnd(
        val end: MappingEnd,
        val place: MappingMemberPlace,
        val contractTypes: List<String> = emptyList(),
        val schema: Schema? = null,
        val holdsNoValueButNull: Boolean = false,
    )

    /** Checks that [pair] has a mapping of its own in each unconverted direction when its values need one. */
    fun check(pair: MappingPair) {
        val (sourceTargets, targetTargets) = resolveOwnMappingTargets(pair) ?: return
        for (flow in pair.unconverted) {
            val (fromCandidates, toCandidates) =
                if (flow.direction == MappingDirection.TO_TARGET) {
                    sourceTargets to targetTargets
                } else {
                    targetTargets to sourceTargets
                }

            val hasMapping = fromCandidates.any { from -> toCandidates.any { to -> ownEntries.maps(from, to) } }
            if (!hasMapping) {
                val input = fromCandidates.first()
                val output = toCandidates.first()
                context.error(
                    code = Code.TYPE_MAPPING,
                    message = "No mapping maps $input toward $output, as '${pair.name}' of ${target.reference} needs",
                    pointer = pair.pointer.text,
                    hint = "Map $input with $output in this direction",
                    requirement = "M4.1",
                )
            }
        }
    }

    /**
     * Returns the source and target ends that a mapping of their own must connect for [pair].
     *
     * Each side is a list, because a reference may be sent as its identity or as its entity. A mapping of one of them is
     * enough.
     *
     * The result is null when the pair needs no such mapping, or when a schema cannot have one (which
     * [reportUnnamedSchemas] reports).
     */
    private fun resolveOwnMappingTargets(
        pair: MappingPair,
    ): Pair<List<MappingOwnEntries.End>, List<MappingOwnEntries.End>>? {
        val (sourceEnd, targetEnd) = resolveNestedEnds(pair) ?: return null
        if (!needsOwnMapping(sourceEnd, targetEnd)) {
            return null
        }

        val sourceTargets = ownMappingEndsOf(sourceEnd)
        val targetTargets = ownMappingEndsOf(targetEnd)
        if (sourceTargets.isEmpty() || targetTargets.isEmpty()) {
            reportUnnamedSchemas(listOf(sourceEnd to sourceTargets, targetEnd to targetTargets), pair)
            return null
        }

        // The same type, or the same schema, passes as it is.
        return if (sourceTargets.none(targetTargets::contains)) sourceTargets to targetTargets else null
    }

    /** Returns the source and target of [pair] at their place, or null for a property that is mapped onto itself. */
    private fun resolveNestedEnds(pair: MappingPair): Pair<NestedEnd, NestedEnd>? {
        val sourceEnd = pair.source
        val targetEnd = pair.target
        // A property mapped onto itself, by a side mapped onto itself, is the same value.
        if (sourceEnd.side.reference == targetEnd.side.reference && sourceEnd.path == targetEnd.path) {
            return null
        }

        val place = contractPlaceOf(sourceEnd) ?: contractPlaceOf(targetEnd) ?: schemaPlaceOf(sourceEnd, targetEnd)
        return nestedEndOf(sourceEnd, place) to nestedEndOf(targetEnd, place)
    }

    /**
     * Returns the place of the values at a contract [end], based on its type.
     *
     * The result is null for a schema, because the other end then decides the place.
     */
    private fun contractPlaceOf(end: MappingEnd): MappingMemberPlace? =
        when (end.side) {
            is MappingSide.Internal -> {
                when (contractForm.expressionOf(end)) {
                    is TypeExpression.ListOf, is TypeExpression.SetOf -> MappingMemberPlace.ELEMENTS
                    is TypeExpression.MapOf -> MappingMemberPlace.MAP_VALUES
                    else -> MappingMemberPlace.VALUE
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
    private fun schemaPlaceOf(
        sourceEnd: MappingEnd,
        targetEnd: MappingEnd,
    ): MappingMemberPlace {
        val schemas = listOf(sourceEnd, targetEnd).map(::schemaOf)
        return when {
            schemas.all { ARRAY in it.types.orEmpty() } -> MappingMemberPlace.ELEMENTS
            schemas.all { it.properties.isEmpty() && it.additionalProperties != null } -> MappingMemberPlace.MAP_VALUES
            else -> MappingMemberPlace.VALUE
        }
    }

    private fun nestedEndOf(
        end: MappingEnd,
        place: MappingMemberPlace,
    ): NestedEnd =
        when (end.side) {
            is MappingSide.Internal -> {
                NestedEnd(end, place, contractTypes = contractForm.ownTypesOf(end))
            }
            is MappingSide.External -> {
                val rootSchema = schemaOf(end)
                val placedSchema = place.of(rootSchema)
                val onlyNull = listOfNotNull(rootSchema, placedSchema).any(::holdsNoValueButNull)
                NestedEnd(end, place, schema = placedSchema, holdsNoValueButNull = onlyNull)
            }
        }

    /** Returns whether the types of [schema] admit no value other than null. */
    private fun holdsNoValueButNull(schema: Schema): Boolean = schema.types?.isEmpty() == true

    /**
     * Returns whether the pair of [sourceEnd] and [targetEnd] needs a mapping of its own.
     *
     * With a contract type on either side, every contract end must hold a type that maps through its own mapping.
     * Between two schemas, it is enough that one of them has properties. A side that holds only null has nothing to map.
     */
    private fun needsOwnMapping(
        sourceEnd: NestedEnd,
        targetEnd: NestedEnd,
    ): Boolean {
        val ends = listOf(sourceEnd, targetEnd)
        if (ends.any { it.holdsNoValueButNull }) {
            return false
        }

        val contractEnds = ends.filter { it.end.side is MappingSide.Internal }
        return if (contractEnds.isEmpty()) {
            ends.any {
                it.schema
                    ?.properties
                    .orEmpty()
                    .isNotEmpty()
            }
        } else {
            contractEnds.none { it.contractTypes.isEmpty() }
        }
    }

    /**
     * Returns how a mapping of its own refers to [nestedEnd].
     *
     * For the contract these are the types or shapes, and for a document the schema that the `$ref` points at. The
     * result is empty for a schema without a `$ref`, or when a collection declares no schema for its content. Such a
     * schema cannot have a mapping of its own (K1.13).
     */
    private fun ownMappingEndsOf(nestedEnd: NestedEnd): List<MappingOwnEntries.End> =
        when (val side = nestedEnd.end.side) {
            is MappingSide.Internal -> nestedEnd.contractTypes.map(MappingOwnEntries.End::Contract)
            is MappingSide.External -> listOfNotNull(nestedEnd.schema?.named).map { MappingOwnEntries.schema(side, it) }
        }

    /**
     * Reports the schemas of [pair] that cannot have a mapping of their own, in a single finding.
     *
     * These are the entries of [ends] whose target list is empty: the schema is missing at the place of the pair, or it
     * is not a `$ref`.
     */
    private fun reportUnnamedSchemas(
        ends: List<Pair<NestedEnd, List<MappingOwnEntries.End>>>,
        pair: MappingPair,
    ) {
        val missingEnds = ends.filter { it.second.isEmpty() }.map { it.first }
        val unnamed = missingEnds.first()
        val other = ends.map { it.first }.first { it !== unnamed }
        val bothUnnamed = missingEnds.size == ends.size
        val message =
            if (bothUnnamed) {
                "${describeEnd(unnamed)} and ${describeEnd(other)} map with each other only through a mapping of " +
                    "their own, but neither has a schema that is a \$ref to a schema"
            } else {
                "${describeEnd(unnamed)} maps with ${describePartner(other)} only through a mapping of its own, " +
                    "but ${describeMissingSchema(unnamed)}"
            }

        context.error(
            code = Code.TYPE_MAPPING,
            message = message,
            pointer = pair.pointer.text,
            hint =
                if (bothUnnamed) {
                    "Name both schemas under components/schemas and map them with each other"
                } else {
                    "Name the schema under components/schemas and map it with ${describePartner(other)}"
                },
            requirement = "M3.13d",
        )
    }

    private fun describeEnd(nestedEnd: NestedEnd): String = "'${nestedEnd.end.path}' of ${nestedEnd.end.side.reference}"

    /** Returns how a finding names [other] as a partner, by its type or shape, or else by its schema. */
    private fun describePartner(other: NestedEnd): String =
        other.contractTypes.firstOrNull() ?: "the schema of ${describeEnd(other)}"

    /** Returns why the schema of [nestedEnd] cannot have a mapping of its own, as text for a finding. */
    private fun describeMissingSchema(nestedEnd: NestedEnd): String =
        when (nestedEnd.place) {
            MappingMemberPlace.VALUE -> "its schema is no \$ref to a schema"
            MappingMemberPlace.ELEMENTS -> describeMissingCollectionSchema(nestedEnd, "items")
            MappingMemberPlace.MAP_VALUES -> describeMissingCollectionSchema(nestedEnd, "additionalProperties")
        }

    /**
     * Returns why the content of the collection [nestedEnd] cannot have a mapping of its own.
     *
     * The collection does not declare [keyword], or the schema under [keyword] is not a `$ref`.
     */
    private fun describeMissingCollectionSchema(
        nestedEnd: NestedEnd,
        keyword: String,
    ): String = if (nestedEnd.schema == null) "it declares no $keyword" else "its $keyword are no \$ref to a schema"

    private fun schemaOf(end: MappingEnd): Schema =
        (end.side as MappingSide.External)
            .at(end.path)
            .orBug("'${end.side.reference}' has no schema at '${end.path}'")

    private companion object {
        const val ARRAY = "array"
    }
}
