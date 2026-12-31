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

import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.PropertyRelation
import dev.buijs.rialto.core.model.api.ShapeRole
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.core.model.api.TypeExpression
import dev.buijs.rialto.core.sources.api.Schema
import dev.buijs.rialto.core.validation.ContractTypes

/**
 * The properties at one place of a mapping side, which an entry must name when it reaches that place (M2.11).
 *
 * The place is the side itself, or a property that a path goes into.
 *
 * @property names the names of the properties, without those that need no name
 * @property inside returns the place inside a property in [names], or null when that property is a scalar
 */
internal class MappingPlace(
    val names: Set<String>,
    val inside: (String) -> MappingPlace?,
)

/**
 * Finds the [MappingPlace] of a side, and from there every place that a path can go into.
 *
 * A place leaves out the properties that need no name: the discriminator of a variant (M3.10), and the properties of a
 * shape whose role is not `caller`.
 */
internal class MappingPlaces(
    private val contract: Contract,
) {
    private val types = ContractTypes(contract)

    /** Returns the place of the properties of [side] itself. */
    fun of(side: MappingSide): MappingPlace =
        when (side) {
            is MappingSide.Internal -> inContract(side.reference)
            is MappingSide.External -> inSchema(side, side.schema)
        }

    /**
     * Returns the place of the properties of the type or shape [name].
     *
     * A property that a shape sends `as: command` leads into the shape it names. Any other property leads into its type.
     */
    private fun inContract(name: String): MappingPlace {
        val shape = contract.shapes[name]
        val properties = types.knownPropertiesOf(name)
        val names = shape?.properties?.filterValues { it.role == ShapeRole.CALLER }?.keys ?: properties.keys
        return MappingPlace(names - contract.discriminatorsOf(name)) { property ->
            val command = shape?.properties?.get(property)?.shape
            val inner = command ?: contentOf(properties.getValue(property).typeExpression)
            inner?.let(::inContract)
        }
    }

    private fun inSchema(
        side: MappingSide.External,
        schema: Schema,
    ): MappingPlace =
        MappingPlace(schema.properties.keys - side.variants.discriminatorsOf(schema)) { property ->
            inSchema(side, schema.properties.getValue(property).content())
        }

    /** Returns the named type that [type] is, or that its elements or values are. Null when that is a scalar. */
    private tailrec fun contentOf(type: TypeExpression): String? =
        when (type) {
            is TypeExpression.Named -> type.name
            is TypeExpression.ListOf -> contentOf(type.element)
            is TypeExpression.SetOf -> contentOf(type.element)
            is TypeExpression.MapOf -> contentOf(type.value)
            is TypeExpression.Scalar -> null
        }
}

/**
 * Returns the properties that a path key can fill inside [property], or null when no path key can lead into it (M2.10).
 *
 * Only a to-one owned child has them, and a value object with properties of its own, so not a wrapper.
 */
internal fun ContractTypes.filledInside(property: Property): Map<String, Property>? =
    when (val declaration = declarationOf(property.typeExpression)) {
        is TypeDecl.Entity -> declaration.properties.takeIf { property.relation == PropertyRelation.OWNED }
        is TypeDecl.Value -> declaration.properties.takeIf { declaration.wraps == null }
        else -> null
    }
