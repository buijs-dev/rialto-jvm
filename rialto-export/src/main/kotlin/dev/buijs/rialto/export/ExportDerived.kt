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

package dev.buijs.rialto.export

import dev.buijs.rialto.core.api.diagnostics.Code
import dev.buijs.rialto.core.api.diagnostics.Location
import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.model.Property
import dev.buijs.rialto.core.api.model.TypeDecl
import dev.buijs.rialto.core.api.model.propertiesOf

/**
 * An exported shape or projection, with the types that its class declares for its properties.
 *
 * The contract takes the type of each property from the source, not from the class. A serializer of the class would
 * then write other values than the contract describes when the two differ. [Check] therefore reports each difference as
 * `RIALTO-E003`.
 *
 * A difference is a property that the source does not have, another type, or another nullability.
 *
 * @property name the name of the shape or projection in the contract
 * @property location where its class is declared
 * @property partial whether a shape is partial. Its class may then hold null for a property that is never null in the
 *   source.
 * @property properties the properties of its class, as the class declares them
 */
internal class ExportDerived(
    val name: String,
    val location: Location,
    val kind: Kind,
    val partial: Boolean,
    val properties: List<Typed>,
) {
    enum class Kind { SHAPE, PROJECTION }

    /**
     * A property of a shape or projection, as its class declares it.
     *
     * @property type the contract type, or null when the declared type has none
     * @property nullable whether the class allows null for the property
     * @property location where the property is declared
     */
    class Typed(
        val name: String,
        val type: String?,
        val nullable: Boolean,
        val location: Location,
    )

    /**
     * Compares each [ExportDerived] with its source in [contract], which holds both the base and the exported types.
     */
    class Check(
        private val contract: Contract,
        private val diagnostics: ExportDiagnostics,
    ) {
        fun check(derived: ExportDerived) {
            val projection =
                if (derived.kind == Kind.PROJECTION) {
                    contract.types.getValue(derived.name) as TypeDecl.Projection
                } else {
                    null
                }

            val origin = projection?.source ?: contract.shapes.getValue(derived.name).source
            // A shape's properties are those of its source; a projection's those its paths end at, as it resolves them.
            val properties = contract.propertiesOf(if (projection == null) origin else derived.name)
            if (properties == null) {
                // The properties cannot be told: a projection may follow its sources in a circle, which a shape of it
                // leaves to that projection.
                projection?.let { circle(derived, it) }
                return
            }

            derived.properties.forEach { typed ->
                val property = properties[typed.name]
                val path = if (projection == null) typed.name else projection.paths.getValue(typed.name)
                val at = At(derived, typed, origin, path)
                when {
                    property == null -> missing(at)
                    typed.type == null -> Unit
                    else -> compare(at, property)
                }
            }
        }

        /**
         * A property of the class, together with the matching property of [origin].
         *
         * In a shape, the matching property has the same name. In a projection, it is the property at the end of
         * [path].
         */
        private class At(
            val derived: ExportDerived,
            val typed: Typed,
            val origin: String,
            val path: String,
        ) {
            val subject: String
                get() = "${derived.name}.${typed.name}"

            /** The name of the matching property, such as `Order.code` or `Order.destination.city`. */
            val of: String
                get() = "$origin.$path"
        }

        /**
         * Reports the projection [derived] as `RIALTO-E004` when its chain of sources leads back to itself.
         *
         * Such a projection has no properties (K1.2). A projection that only leads into a circle, without being part of
         * it, is not reported here. The projections in the circle are reported instead.
         */
        private fun circle(
            derived: ExportDerived,
            projection: TypeDecl.Projection,
        ) {
            val chain = mutableListOf(derived.name)
            var current: String? = projection.source
            while (current != null && current !in chain) {
                chain += current
                current = (contract.types[current] as? TypeDecl.Projection)?.source
            }

            if (current == derived.name) {
                diagnostics.error(
                    code = Code.UNKNOWN_CLASS,
                    message =
                        "@Projection on ${derived.name}: its sources go round in a circle, " +
                            (chain + derived.name).joinToString(" → "),
                    location = derived.location,
                    hint = "Let one of them project an entity or a value",
                )
            }
        }

        private fun missing(at: At) {
            if (at.derived.kind == Kind.SHAPE) {
                mismatch(
                    at = at,
                    message = "${at.subject}: ${at.origin} has no property ${at.path}",
                    hint = "A shape holds properties of its source: take it out, or add it to ${at.origin}",
                )
            } else {
                mismatch(
                    at = at,
                    message = "${at.subject}: the path ${at.path} ends at no property of ${at.origin}",
                    hint = "Name a property of ${at.origin}, or a path to one with @Source",
                )
            }
        }

        private fun compare(
            at: At,
            property: Property,
        ) {
            val declared = at.typed.type!!
            if (loose(declared) != loose(property.type)) {
                mismatch(
                    at = at,
                    message = "${at.subject}: its type is $declared, where ${at.of} is ${property.type}",
                    hint = "Declare it with the type of ${at.of}",
                )
                return
            }

            nullability(at, property.nullable)
        }

        /**
         * Reports a property whose nullability does not fit that of the source.
         *
         * A projection property must be nullable exactly when the property at the end of its path is. That property
         * also counts as nullable when an earlier property on the path is.
         *
         * A shape property may be nullable only when the source property is, or when the shape is partial. It may
         * always be non-null.
         */
        private fun nullability(
            at: At,
            nullable: Boolean,
        ) {
            val declared = at.typed.nullable
            val shape = at.derived.kind == Kind.SHAPE
            val mayBeNull = nullable || at.derived.partial
            val allowed = if (shape) !declared || mayBeNull else declared == nullable
            if (allowed) {
                return
            }

            if (declared) {
                val unless = if (shape) ", unless the shape is partial" else ""
                mismatch(
                    at = at,
                    message = "${at.subject} may be null, where ${at.of} may not$unless",
                    hint = "Declare it as never null" + if (shape) ", or make the shape partial" else "",
                )
            } else {
                mismatch(
                    at = at,
                    message = "${at.subject} is never null, where ${at.of} may be null",
                    hint = "Declare it as nullable",
                )
            }
        }

        private fun mismatch(
            at: At,
            message: String,
            hint: String,
        ) {
            diagnostics.error(
                code = Code.ANNOTATION_ARGUMENT,
                message = message,
                location = at.typed.location,
                hint = hint,
            )
        }

        private companion object {
            /** Matches the precision and scale of a decimal, which a shape or projection takes from its source. */
            val PRECISION = Regex("""(?<=decimal)\(\d+,\d+\)""")

            /**
             * Returns [type] without the precision and scale of a decimal, and without the space after the comma of a
             * map.
             */
            fun loose(type: String): String = type.replace(PRECISION, "").replace(", ", ",")
        }
    }
}
