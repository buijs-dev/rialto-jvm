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

import dev.buijs.rialto.core.diagnostics.Code
import dev.buijs.rialto.core.diagnostics.Diagnostics
import dev.buijs.rialto.core.diagnostics.Location
import dev.buijs.rialto.core.model.Contract
import dev.buijs.rialto.core.model.Property
import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.core.validation.propertiesOf

/**
 * An exported shape or projection, [name], with the types its class gives its [properties]. The contract takes the
 * type of each from the source, so the class is held against it: [Check] reports a property the source does not
 * have, and a type or a nullability that differs from it, as a serializer of the class would write other values than
 * the contract describes.
 *
 * @property partial whether a shape is partial: its class may then hold null for a property that is never null
 */
internal class Derived(
    val name: String,
    val location: Location,
    val kind: Kind,
    val partial: Boolean,
    val properties: List<Typed>,
) {
    enum class Kind { SHAPE, PROJECTION }

    /** A property of the class: its contract type, null when it has none, whether it is nullable, and its place. */
    class Typed(
        val name: String,
        val type: String?,
        val nullable: Boolean,
        val location: Location,
    )

    /** Holds each [Derived] against the [contract] it was exported into: the base and the exported types. */
    class Check(
        private val contract: Contract,
        private val diagnostics: Diagnostics,
    ) {
        fun check(derived: Derived) {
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
         * A property of the class, and the property of [origin] it stands for: by its name in a shape, or for a
         * projection at the end of its [path].
         */
        private class At(
            val derived: Derived,
            val typed: Typed,
            val origin: String,
            val path: String,
        ) {
            val subject: String
                get() = "${derived.name}.${typed.name}"

            /** The property it stands for, such as `Order.code` or `Order.destination.city`. */
            val of: String
                get() = "$origin.$path"
        }

        /**
         * Reports the projection [derived] when following its source, and that of its source, leads back to it: it
         * then has no properties (K1.2). A projection that leads into a circle without being part of it is left to
         * those in it.
         */
        private fun circle(
            derived: Derived,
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
                    hint = "Name a property of ${at.origin}, or a path to one with @From",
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
         * Reports a nullability that differs from that of the source: a projection property is nullable exactly when
         * a property on its path is; a shape property may be null only where its source may, or in a partial shape.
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
            /** The precision and scale of a decimal, which a property of a shape or projection takes from its source. */
            val PRECISION = Regex("""(?<=decimal)\(\d+,\d+\)""")

            /** [type] without precision and scale, and without the space a map may have after its comma. */
            fun loose(type: String): String = type.replace(PRECISION, "").replace(", ", ",")
        }
    }
}
