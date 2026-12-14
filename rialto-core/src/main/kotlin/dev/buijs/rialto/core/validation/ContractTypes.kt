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
 * Returns the properties of the type or shape [name] as validation resolves them.
 *
 * An entity or value object has its own properties. A projection has, for each path, the property the path ends at,
 * nullable when any property on the path is. A shape has those of the type it shapes, and a union the identity
 * properties its entity variants share. An enum has none, and neither has a union of value objects: that is known,
 * so the result is an empty map. The result is null when it cannot be told: for an unknown name, or for sources that
 * go round in a circle. A generator, or the export from code (C8.1), uses this to see a type as the checks see it.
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
     * Returns the properties of the type or shape [name], following a projection or shape to its source.
     *
     * For a union these are the identity properties that every entity variant has, with the same type; value object
     * variants are ignored. An enum, or a union of value objects, is known to have none: the result is an empty map,
     * so a property asked of it does not resolve. The result is null when the properties cannot be told, for an
     * unknown name or for sources that go round in a circle; the checks that report those ask nothing further.
     */
    fun propertiesOf(name: String): Map<String, Property>? = propertiesOf(name, open = emptySet())

    /**
     * Returns the properties of the type or shape [name] in a contract that passed the checks of the format.
     *
     * The checks of the profiles use this: in such a contract every name resolves and no sources go round in a circle
     * (K1.2), so the properties can always be told. It throws a [NullPointerException] otherwise.
     */
    fun knownPropertiesOf(name: String): Map<String, Property> = propertiesOf(name)!!

    /**
     * Checks whether following the source of the projection [name], and that of its source, goes round in a circle.
     *
     * The source of a projection is a type (K1.2), so the way only leads through projections.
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
     * Returns the properties of [name], or null when they cannot be told; see the public [propertiesOf].
     *
     * [open] holds what is being looked up, so that a circle ends where it meets itself: a projection or shape by its
     * name while its source is followed, and a projection property as `Type.property` while its path is resolved.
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
     * Returns the property [property] of the type or shape [owner], or null when it does not resolve.
     *
     * For a projection it resolves the path of that one property, not of every property: a path may pass through a
     * type that refers back to the projection (`parent.id`, where `parent` is the projection itself), and only a path
     * that leads back to the same property is a circle. A projection property is nullable when its path can end in
     * null, as `address.city` through a nullable `address` does.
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
     * Returns the scalar that [type] stands for: the scalar itself, or the scalar a value object wraps.
     *
     * Returns null for any other type, including a collection, and for a `wraps` that is not a scalar (K2.12 reports
     * that).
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

    /** Returns the declaration of the named type [type], or null for a scalar, a collection or an unknown name. */
    fun declarationOf(type: TypeExpression): TypeDecl? =
        (type as? TypeExpression.Named)?.let { contract.types[it.name] }

    /** A resolved property path: its final property and whether it crossed a collection. */
    data class ResolvedPath(
        val property: Property,
        val crossesCollection: Boolean,
        /** Whether any property on the path is nullable, the last one included, so that the path can end in null. */
        val nullable: Boolean,
    )

    /**
     * Resolves the dotted property [path] (`destination.city`) from the type [root].
     *
     * It steps through named types and through the elements of lists and sets, but not into maps. It returns null when
     * a segment is not a property of the type before it, also when a segment follows a scalar or a map.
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
