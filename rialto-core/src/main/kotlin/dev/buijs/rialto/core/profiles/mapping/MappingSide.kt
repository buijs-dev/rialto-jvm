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

import dev.buijs.rialto.core.document.api.LocatedDocument
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.ShapeUpdateStrategy
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.core.sources.SchemaVariants
import dev.buijs.rialto.core.sources.api.Schema
import dev.buijs.rialto.core.sources.api.SchemaDialect
import dev.buijs.rialto.core.sources.api.SourceContent
import dev.buijs.rialto.core.sources.api.Sources
import dev.buijs.rialto.core.utilities.orBug
import dev.buijs.rialto.core.validation.ContractTypes

/**
 * The `source` or `target` of a mapping entry.
 *
 * A side is a type or shape of the contract, or a schema in a document.
 *
 * @property reference the side as the entry names it
 * @property names the names of its properties
 * @property required the names of the properties it requires (M2.8). An external schema lists them in `required`. In an
 *   entity, value object or projection, they are the properties that are not nullable and have no default. The value is
 *   null for a shape, union or enum, whose coverage the generators check.
 */
internal sealed class MappingSide {
    abstract val reference: String
    abstract val names: Set<String>
    abstract val required: Set<String>?

    /**
     * Whether the side tells an absent property apart from null (M3.11).
     *
     * This is true for an external schema, and for a shape that is partial or updates by merge patch.
     */
    abstract val keepsPresence: Boolean

    /** Returns the names of the properties that the [path] goes through on this side (M2.12). */
    abstract fun stepsOf(path: String): List<String>

    /** A schema in an OpenAPI, AsyncAPI or JSON Schema document. */
    class External(
        override val reference: String,
        val schema: Schema,
        /** The unions of the document, of which a schema of this side can be a variant (M3.10). */
        val variants: SchemaVariants,
    ) : MappingSide() {
        override val names: Set<String> = schema.properties.keys
        override val required: Set<String> = schema.required
        override val keepsPresence: Boolean = true

        /** The discriminators of the union schemas in the document that this side is a variant of (M3.10). */
        val variantOf: Set<String> = variants.discriminatorsOf(schema)

        /** The discriminators that the side itself declares, which are empty when it is not a union. */
        val discriminators: Set<String> = schema.discriminators

        override fun stepsOf(path: String): List<String> = schema.stepsOf(path)

        /** Returns the schema at the end of [steps], or null when one of them is missing. */
        fun at(steps: List<String>): Schema? =
            steps.fold(schema as Schema?) { current, name -> current?.properties?.get(name) }
    }

    /** A type or shape of the contract. */
    class Internal(
        override val reference: String,
        override val names: Set<String>,
        /**
         * The declaration of each property by name.
         *
         * For a shape or projection, this is the declaration that its source gives. For a union, only the identity
         * properties that all entity variants share are included.
         */
        val properties: Map<String, Property>,
        override val required: Set<String>? = null,
        override val keepsPresence: Boolean = false,
        /** The entity that the side is, or that its shape or projection reads from. Null when there is none. */
        val entity: String? = null,
        /** The union that the side is, or null when it is not a union. */
        val union: TypeDecl.Union? = null,
    ) : MappingSide() {
        override fun stepsOf(path: String): List<String> = path.split('.')
    }

    companion object {
        /** Returns the side that [reference] names, in a contract whose references all resolve. */
        fun of(
            reference: String,
            contract: Contract,
            sources: Sources,
        ): MappingSide =
            if ('#' in reference) {
                external(reference, contract, sources)
            } else {
                internal(reference, contract)
            }

        private fun external(
            reference: String,
            contract: Contract,
            sources: Sources,
        ): External {
            val (document, dialect) = documentOf(reference, contract, sources)
            return External(
                reference = reference,
                schema = schemaOf(reference, contract, sources),
                variants = SchemaVariants(document, dialect),
            )
        }

        /**
         * Returns the schema that [reference] names, in a contract whose references all resolve.
         *
         * Use this when only the schema matters. An [External] also looks for the unions in the whole document.
         */
        fun schemaOf(
            reference: String,
            contract: Contract,
            sources: Sources,
        ): Schema {
            val (document, dialect) = documentOf(reference, contract, sources)
            val node = sources.element(reference).orBug("The reference '$reference' points at nothing")
            return Schema(document, dialect, listOf(node))
        }

        /** Returns the document that [reference] points into, and how its schemas are read. */
        private fun documentOf(
            reference: String,
            contract: Contract,
            sources: Sources,
        ): Pair<LocatedDocument, SchemaDialect> {
            val name = reference.substringBefore('#')
            val document = (sources.loaded.getValue(name) as SourceContent.Document).document
            return document to SchemaDialect.of(contract.sources.getValue(name).kind, document.root)
        }

        private fun internal(
            reference: String,
            contract: Contract,
        ): Internal {
            val properties = ContractTypes(contract).knownPropertiesOf(reference)
            val shape = contract.shapes[reference] ?: return type(reference, contract, properties)
            return Internal(
                reference = reference,
                names = shape.properties.keys,
                properties = properties.filterKeys { it in shape.properties },
                keepsPresence = shape.partial || shape.strategy == ShapeUpdateStrategy.MERGE_PATCH,
                entity = entityOf(shape.source, contract),
            )
        }

        /**
         * Returns the side for the contract type [reference], with its [properties] as [ContractTypes] resolves them.
         */
        private fun type(
            reference: String,
            contract: Contract,
            properties: Map<String, Property>,
        ): Internal =
            when (val type = contract.types.getValue(reference)) {
                is TypeDecl.Entity -> {
                    Internal(
                        reference = reference,
                        names = type.properties.keys,
                        properties = properties,
                        required = requiredOf(type.properties),
                        entity = reference,
                    )
                }
                is TypeDecl.Value -> {
                    Internal(
                        reference = reference,
                        names = type.properties.keys,
                        properties = properties,
                        required = requiredOf(type.properties),
                    )
                }
                is TypeDecl.Projection -> {
                    // A projection property is nullable when its path can end in null (ContractTypes).
                    Internal(
                        reference = reference,
                        names = type.paths.keys,
                        properties = properties,
                        required = requiredOf(properties),
                        entity = entityOf(type.source, contract),
                    )
                }
                is TypeDecl.Union -> {
                    Internal(
                        reference = reference,
                        names = variantNames(type, contract) + type.discriminator,
                        properties = properties,
                        union = type,
                    )
                }
                is TypeDecl.Enum -> {
                    Internal(reference = reference, names = emptySet(), properties = emptyMap())
                }
            }

        /** Returns the names of the properties of all variants of [union]. */
        private fun variantNames(
            union: TypeDecl.Union,
            contract: Contract,
        ): Set<String> {
            val types = ContractTypes(contract)
            return union.variants.values
                .flatMap { types.knownPropertiesOf(it).keys }
                .toSet()
        }

        /** Returns the names of the [properties] that are not nullable and have no default (M2.8). */
        fun requiredOf(properties: Map<String, Property>): Set<String> =
            properties.filterValues { !it.nullable && it.default == null }.keys

        /** Returns the entity [name], or the entity that the projection [name] reads from. Other types give null. */
        private fun entityOf(
            name: String,
            contract: Contract,
        ): String? =
            when (val type = contract.types[name]) {
                is TypeDecl.Entity -> name
                is TypeDecl.Projection -> entityOf(type.source, contract)
                else -> null
            }
    }
}
