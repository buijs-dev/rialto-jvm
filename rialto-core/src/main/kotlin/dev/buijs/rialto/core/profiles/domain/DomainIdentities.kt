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

import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.model.Property
import dev.buijs.rialto.core.api.model.TypeDecl
import dev.buijs.rialto.core.api.model.TypeExpression
import dev.buijs.rialto.core.validation.ContractTypes
import tools.jackson.databind.JsonNode

/**
 * Resolves which properties identify each entity of a contract (D2.2).
 *
 * Several checks need the identity of an entity. They all use this class, so they agree on the answer.
 *
 * An identity is resolved when every identity property exists on the entity and none of them leads back to the entity.
 * [DomainTypeChecks] reports any other identity as `RIALTO-P001`. This class treats such an identity as having no
 * properties.
 */
internal class DomainIdentities(
    private val contract: Contract,
) {
    private val types = ContractTypes(contract)

    /** The entities whose identity is resolved, by name. */
    private val resolved: Map<String, TypeDecl.Entity> by lazy {
        contract.types
            .mapNotNull { (name, type) -> (type as? TypeDecl.Entity)?.let { name to it } }
            .filter { (name, entity) ->
                entity.identity.all { it in entity.properties && !leadsBack(name, it) }
            }.toMap()
    }

    /**
     * Returns the identity properties that a reference to the type [name] can hold.
     *
     * An entity gives one map of properties by name. A union gives one map per variant, because variants share an
     * identity type but may name the properties differently (D2.6).
     *
     * The map is empty for an unresolved identity and for a variant that is not an entity.
     *
     * @return the maps, or null when the type is not an entity or a union
     */
    fun of(name: String): List<Map<String, Property>>? =
        when (val type = contract.types.getValue(name)) {
            is TypeDecl.Entity -> listOf(propertiesOf(name))
            is TypeDecl.Union -> type.variants.values.map(::propertiesOf)
            else -> null
        }

    /**
     * Returns the values of the identity properties of [item], in the order of the identity.
     *
     * For a union, the discriminator of [item] tells which variant to use.
     *
     * @param type the type of [item]
     * @return the values, or null when [type] is not an entity or union, the discriminator names no variant, or the
     *   identity is not resolved
     */
    fun valuesOf(
        item: JsonNode,
        type: TypeExpression,
    ): List<JsonNode>? {
        val name = (type as? TypeExpression.Named)?.name
        val union = contract.types[name] as? TypeDecl.Union
        val entity = resolved[if (union == null) name else union.variantOf(item)]
        return entity?.identity?.map { item.path(it) }
    }

    /**
     * Checks whether the identity [property] of the entity [name] leads back to that entity.
     *
     * The type of the property can be the entity itself, or can contain it through its own identity or properties. The
     * identity would then contain itself and never end in a scalar.
     */
    fun leadsBack(
        name: String,
        property: String,
    ): Boolean {
        val identity = types.knownPropertiesOf(name).getValue(property)
        val open = ArrayDeque(identity.typeExpression.names())
        val seen = mutableSetOf<String>()
        while (open.isNotEmpty()) {
            val next = open.removeFirst()
            if (seen.add(next)) {
                open += identifiedBy(next)
            }
        }

        return name in seen
    }

    /**
     * Returns the types that make up the identity of the type [name].
     *
     * For an entity these are the types of its identity properties, and for a union its variants. Any other type has no
     * identity, so the types of all its properties count.
     */
    private fun identifiedBy(name: String): List<String> {
        val properties =
            when (val type = contract.types.getValue(name)) {
                is TypeDecl.Union -> return type.variants.values.toList()
                is TypeDecl.Entity -> type.identity.mapNotNull { type.properties[it] }
                else -> types.knownPropertiesOf(name).values
            }

        return properties.flatMap { it.typeExpression.names() }
    }

    private fun propertiesOf(name: String): Map<String, Property> {
        val entity = resolved[name] ?: return emptyMap()
        return entity.properties.filterKeys { it in entity.identity }
    }
}

/** Returns the variant that the discriminator of [value] names, or null when it names none. */
internal fun TypeDecl.Union.variantOf(value: JsonNode): String? {
    val tag = value.path(discriminator)
    return if (tag.isString) variants[tag.asString()] else null
}
