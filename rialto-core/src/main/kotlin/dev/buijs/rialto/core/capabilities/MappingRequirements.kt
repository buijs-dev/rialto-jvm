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

package dev.buijs.rialto.core.capabilities

import dev.buijs.rialto.core.model.Contract
import dev.buijs.rialto.core.model.Keys
import dev.buijs.rialto.core.model.Mapping
import dev.buijs.rialto.core.model.Property
import dev.buijs.rialto.core.model.PropertyMapping
import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.core.model.TypeExpression
import dev.buijs.rialto.core.model.UpdateStrategy
import dev.buijs.rialto.core.model.Values
import dev.buijs.rialto.core.validation.Pointer

/** Finds the mapping capabilities of each mapping entry and of the properties of its contract sides. */
internal fun mappingRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.MAPPING) {
        contract.mappings.forEachIndexed { index, mapping ->
            entry(contract, Pointer.of(Keys.MAPPINGS, index), mapping)
        }
    }

private fun Found.entry(
    contract: Contract,
    at: Pointer,
    mapping: Mapping,
) {
    if (mapping.direction == Values.BOTH) {
        add("direction.reverse", at / Keys.DIRECTION)
    }

    if (mapping.variants.isNotEmpty()) {
        add(UNION, at / Keys.VARIANTS)
    }

    properties(at / Keys.PROPERTIES, mapping)
    // The contract sides, each at its own key.
    val sides = listOf(Keys.SOURCE to mapping.source, Keys.TARGET to mapping.target)
    sides.filter { (_, name) -> '#' !in name }.forEach { (key, name) -> side(contract, at / key, name) }
}

private fun Found.properties(
    at: Pointer,
    mapping: Mapping,
) {
    mapping.properties.forEach { (name, property) ->
        property(at / name, property)
        if ('.' in name) {
            add("nested.path", at / name)
        }
    }
}

private fun Found.property(
    at: Pointer,
    property: PropertyMapping,
) {
    if (property.converter != null) {
        add("converter.external", at / Keys.CONVERTER)
    }

    if (property.custom) {
        add("custom", at / Keys.CUSTOM)
    }

    if (property.members.isNotEmpty()) {
        add("enum", at / Keys.MEMBERS)
    }

    input(at, property)
}

/** Adds what a property entry declares about its input: how a set treats duplicates, and a presence flag. */
private fun Found.input(
    at: Pointer,
    property: PropertyMapping,
) {
    if (property.onDuplicate != null) {
        add("collection.set", at / Keys.ON_DUPLICATE)
    }

    // A presence flag reads a partial input (M3.11 needs M3.2).
    if (property.presence != null) {
        add("partial", at / Keys.PRESENCE)
        add("presence", at / Keys.PRESENCE)
    }
}

/**
 * Adds the capabilities of the contract side [name] of a mapping: of its properties and of the type or shape itself.
 *
 * Sides that name an external schema (with a `#`) are not passed here.
 */
private fun Found.side(
    contract: Contract,
    at: Pointer,
    name: String,
) {
    contract
        .selectedProperties(name)
        .values
        .flatMap { typeCapabilities(contract, it) }
        .forEach { add(it, at) }

    val shape = contract.shapes[name]
    val partial = shape?.partial == true || shape?.strategy == UpdateStrategy.MERGE_PATCH
    if (partial) {
        add("partial", at)
    }

    if (contract.types[name] is TypeDecl.Union) {
        add(UNION, at)
    }
}

/**
 * Returns the mapping capabilities the type of [property] needs.
 *
 * A list needs `collection`; a set or a map needs `collection` and `collection.set`. Each named type adds the
 * capability of its kind; an unparsable type needs nothing.
 */
private fun typeCapabilities(
    contract: Contract,
    property: Property,
): Set<String> {
    val expression = TypeExpression.parse(property.type) ?: return emptySet()
    val found = mutableSetOf<String>()
    when (expression) {
        is TypeExpression.ListOf -> found += "collection"
        is TypeExpression.SetOf, is TypeExpression.MapOf -> found += setOf("collection", "collection.set")
        else -> Unit
    }

    expression.names().forEach { name ->
        when (val type = contract.types[name]) {
            is TypeDecl.Enum -> found += "enum"
            is TypeDecl.Value -> found += if (type.wraps != null) "wrapper" else "nested"
            is TypeDecl.Entity -> found += "nested"
            is TypeDecl.Union -> found += UNION
            else -> Unit
        }
    }

    return found
}

/** The capability of a union: `mapping.union`. */
private const val UNION = "union"
