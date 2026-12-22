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

import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.model.Property
import dev.buijs.rialto.core.api.model.TypeDecl
import dev.buijs.rialto.core.api.model.TypeExpression

/**
 * Looks up the properties of types and shapes, and resolves property paths.
 *
 * Several kinds of type have no property list of their own. A projection takes its properties from its source, and a
 * shape from the type it shapes. A union only has the identity that its variants share.
 *
 * Checks use this class for questions such as "does `destination.city` exist on this type?". That way, every check gets
 * the same answer.
 */
internal class ContractTypes(
    private val contract: Contract,
) {
    /**
     * Returns the properties of the type or shape [name].
     *
     * **Projections and shapes.** These are followed to their source. A shape gives all properties of its source, not
     * only the ones it selects. A projection leaves out a property whose path does not resolve.
     *
     * **Unions.** The result holds the identity properties that every entity variant has with the same type. Variants
     * that are value objects are ignored.
     *
     * **Empty map.** An enum has no properties, and neither has a union of only value objects. A property looked up on
     * such a type does not resolve.
     *
     * **Null.** The properties are unknown when [name] or a source does not exist, or when the sources form a circle.
     * Other checks report those mistakes, so a caller can skip a null.
     */
    fun propertiesOf(name: String): Map<String, Property>? = propertiesOf(name, open = emptySet())

    /**
     * Returns the properties of the type or shape [name] in a contract that passed the checks of the format.
     *
     * The checks of the profiles use this function. By then every name resolves and no sources form a circle, so the
     * properties are always known (K1.2).
     *
     * @throws NullPointerException when the properties are unknown, because the contract did not pass those checks
     */
    fun knownPropertiesOf(name: String): Map<String, Property> = propertiesOf(name)!!

    /**
     * Checks whether following the source of the projection [name], step by step, ends up in a circle.
     *
     * Only projections are followed, because the source of a projection is always a type and never a shape (K1.2).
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
     * Returns the properties of [name], or null when they are unknown, as the public [propertiesOf] describes.
     *
     * [open] holds the lookups that are still in progress, so that a circle ends where it started. A projection or
     * shape is in it by name while its source is followed. A projection property is in it as `Type.property` while its
     * path is resolved.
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
     * **Circles.** For a projection, only the path of this one property is resolved. That path may pass through a type
     * that refers back to the projection, as `parent.id` does when `parent` is the projection itself. Only a path that
     * leads back to the same property is a circle.
     *
     * **Null values.** A projection property is nullable when any property on its path is. For example: `address.city`
     * is nullable when `address` is.
     *
     * **Other types.** These are looked up with [propertiesOf].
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
     * Returns the scalar that [type] stands for, which is the scalar itself or the one a value object wraps.
     *
     * Returns null for any other type, including a collection. It also returns null when `wraps` is not a scalar, which
     * another check reports (K2.12).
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

    /**
     * A resolved property path.
     *
     * @property property the last property on the path
     * @property crossesCollection whether any property on the path, including the last one, is a list or a set
     */
    data class ResolvedPath(
        val property: Property,
        val crossesCollection: Boolean,
        /** Whether any property on the path, including the last one, is nullable. The path can then end in null. */
        val nullable: Boolean,
    )

    /**
     * Resolves the dotted property [path], such as `destination.city`, from the type or shape [root].
     *
     * The path can go through named types and through the elements of lists and sets, but not into maps. Returns null
     * when a segment is not a property of the type before it. A segment after a scalar or a map never resolves.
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
