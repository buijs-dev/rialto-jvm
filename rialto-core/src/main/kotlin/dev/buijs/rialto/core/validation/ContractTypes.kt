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

package dev.buijs.rialto.core.validation

import dev.buijs.rialto.core.model.Contract
import dev.buijs.rialto.core.model.Property
import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.core.model.TypeExpression

/**
 * The properties of the type or shape [name] as validation resolves them: of an entity or value its own, of a
 * projection the property each path ends at (nullable when a property on its path is), of a shape those of the type
 * it shapes, of a union the identity its entity variants share. An enum has none, and neither has a union of value
 * objects: that is known, so it is an empty map. Null when it cannot be told: for an unknown name, or sources that go
 * round in a circle. A generator, or the export from code (C8.1), asks it to see a type as the checks see it.
 */
fun Contract.propertiesOf(name: String): Map<String, Property>? = ContractTypes(this).propertiesOf(name)

/**
 * Looks up the properties of types and shapes, and resolves property paths.
 *
 * Several kinds of type have no property list of their own: a projection takes its properties from its source,
 * a shape from the type it shapes, and a union only shares the identity of its variants. Checks that ask
 * "does `destination.city` exist on this type?" use this class, so that answer is the same in every check.
 */
internal class ContractTypes(
    private val contract: Contract,
) {
    /**
     * The properties of the type or shape [name], following a projection or shape to its source; for a union the
     * identity properties every variant has with the same type. An enum, or a union of value objects, is known to
     * have none: an empty map, so a property that is asked of it does not resolve. Null when the properties cannot
     * be told, for an unknown name or sources that go round in a circle: the checks that reported that ask no more.
     */
    fun propertiesOf(name: String): Map<String, Property>? = propertiesOf(name, open = emptySet())

    /**
     * The properties of the type or shape [name] of a contract that passed the checks of the format, as the checks
     * of the profiles ask them: every name resolves there and no sources go round in a circle (K1.2), so they can
     * always be told.
     */
    fun knownPropertiesOf(name: String): Map<String, Property> = propertiesOf(name)!!

    /**
     * Whether following the source of the projection [name], and that of its source, goes round in a circle. The
     * source of a projection is a type (K1.2), so the way only leads through projections.
     */
    fun circularSource(name: String): Boolean {
        val seen = mutableSetOf<String>()
        var current: String? = name
        while (current != null) {
            if (!seen.add(current)) {
                return true
            }

            current = (contract.types[current] as? TypeDecl.Projection)?.source
        }

        return false
    }

    /**
     * [open] holds what is being looked up, so that a circle ends where it meets itself: a projection or shape by
     * its name while its source is followed, and a projection property as `Type.property` while its path is
     * resolved.
     */
    private fun propertiesOf(
        name: String,
        open: Set<String>,
    ): Map<String, Property>? {
        // A projection or shape whose sources go round in a circle has no properties.
        if (name in open) {
            return null
        }

        return when (val type = contract.types[name]) {
            is TypeDecl.Entity -> {
                type.properties
            }
            is TypeDecl.Value -> {
                type.properties
            }
            is TypeDecl.Union -> {
                val variants =
                    type.variants.values.mapNotNull {
                        contract.types[it] as? TypeDecl.Entity
                    }

                val first = variants.firstOrNull()
                val shared =
                    first?.properties?.filter { (property, declaration) ->
                        property in first.identity &&
                            variants.all {
                                property in it.identity &&
                                    it.properties[property]?.type == declaration.type
                            }
                    }

                shared.orEmpty()
            }
            is TypeDecl.Enum -> {
                emptyMap()
            }
            is TypeDecl.Projection -> {
                if (propertiesOf(type.source, open + name) == null) {
                    return null
                }

                // Each projection property is the property its source path ends in.
                val properties = mutableMapOf<String, Property>()
                type.paths.keys.forEach { property ->
                    val resolved = propertyOf(name, property, open)
                    if (resolved != null) {
                        properties[property] = resolved
                    }
                }

                properties
            }
            null -> {
                contract.shapes[name]?.let { propertiesOf(it.source, open + name) }
            }
        }
    }

    /**
     * The property [property] of the type [owner]. For a projection it resolves the path of that property only, not
     * of every property: a path may pass through a type that refers back to the projection (`parent.id`, where
     * `parent` is the projection itself), and only a property whose path leads back to that same property is a
     * circle. A projection property is nullable when its path can end in null: `address.city` through a nullable
     * `address` is.
     */
    private fun propertyOf(
        owner: String,
        property: String,
        open: Set<String>,
    ): Property? {
        val projection =
            contract.types[owner] as? TypeDecl.Projection
                ?: return propertiesOf(owner, open)?.get(property)

        val path = projection.paths[property] ?: return null
        val key = "$owner.$property"
        return if (key in open) {
            null
        } else {
            resolve(projection.source, path, crossed = false, nullable = false, open + key)?.let { resolved ->
                resolved.property.copy(nullable = resolved.nullable)
            }
        }
    }

    /**
     * The scalar [type] stands for: a scalar itself, or the scalar a value object wraps. Null for any other type,
     * also for a collection, and for a `wraps` that is no scalar (K2.12 reports it).
     */
    fun scalarOf(type: TypeExpression): TypeExpression.Scalar? =
        when (type) {
            is TypeExpression.Scalar -> {
                type
            }
            is TypeExpression.Named -> {
                val wraps = (contract.types[type.name] as? TypeDecl.Value)?.wraps
                wraps?.let { TypeExpression.parse(it) as? TypeExpression.Scalar }
            }
            else -> {
                null
            }
        }

    /** The declaration of the named type [type] is, or null for a scalar, a collection or an unknown name. */
    fun declarationOf(type: TypeExpression): TypeDecl? =
        (type as? TypeExpression.Named)?.let { contract.types[it.name] }

    /** A resolved property path: its final property and whether it crossed a collection. */
    data class ResolvedPath(
        val property: Property,
        val crossesCollection: Boolean,
        /** Whether a property on the path is nullable, the last one included: then the path can end in null. */
        val nullable: Boolean,
    )

    /**
     * Resolves the dotted property [path] (`destination.city`) from the type [root], stepping through named types
     * and the elements of lists and sets; null when a segment is not a property of the type before it.
     */
    fun resolvePath(
        root: String,
        path: String,
    ): ResolvedPath? = resolve(root, path, crossed = false, nullable = false, open = emptySet())

    private fun resolve(
        owner: String,
        path: String,
        crossed: Boolean,
        nullable: Boolean,
        open: Set<String>,
    ): ResolvedPath? {
        val property = propertyOf(owner, path.substringBefore('.'), open) ?: return null
        val canBeNull = nullable || property.nullable
        val expression = TypeExpression.parse(property.type) ?: return null
        val element =
            when (expression) {
                is TypeExpression.ListOf -> expression.element
                is TypeExpression.SetOf -> expression.element
                else -> expression
            }

        val crosses = crossed || element != expression
        if ('.' !in path) {
            return ResolvedPath(property, crosses, canBeNull)
        }

        // A scalar has no properties: a further segment does not resolve.
        val next = (element as? TypeExpression.Named)?.name ?: return null
        return resolve(next, path.substringAfter('.'), crosses, canBeNull, open)
    }
}
