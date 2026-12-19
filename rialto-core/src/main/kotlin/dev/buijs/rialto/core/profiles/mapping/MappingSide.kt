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

import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.model.Property
import dev.buijs.rialto.core.api.model.ShapeUpdateStrategy
import dev.buijs.rialto.core.api.model.TypeDecl
import dev.buijs.rialto.core.api.sources.Schema
import dev.buijs.rialto.core.api.sources.SchemaDialect
import dev.buijs.rialto.core.api.sources.SourceContent
import dev.buijs.rialto.core.api.sources.Sources
import dev.buijs.rialto.core.validation.ContractTypes

/**
 * One side of a mapping entry, `source` or `target`: a contract type or shape, or a schema in a source.
 *
 * @property reference the side as the entry names it
 * @property names the names of its properties
 * @property required the properties it requires (M2.8): for an external schema those in `required`, for a contract
 *   entity, value or projection those that are not nullable and have no default; null for a shape, a union or an
 *   enum, whose coverage the generators check
 */
internal sealed class MappingSide {
    abstract val reference: String
    abstract val names: Set<String>
    abstract val required: Set<String>?

    /**
     * Whether the side tells an absent property apart from null (M3.11).
     *
     * True for an external schema, and for a shape that is partial or updates by merge patch.
     */
    abstract val keepsPresence: Boolean

    /** A schema in an OpenAPI, AsyncAPI or JSON Schema document. */
    class External(
        override val reference: String,
        val schema: Schema,
    ) : MappingSide() {
        override val names: Set<String> = schema.properties.keys
        override val required: Set<String> = schema.required
        override val keepsPresence: Boolean = true

        /** Returns the schema at the dotted [path] of property names, or null when one of them is missing. */
        fun at(path: String): Schema? = schema.at(path)
    }

    /** A type or shape of the contract. */
    class Internal(
        override val reference: String,
        override val names: Set<String>,
        /** The declaration of each property; for a shape or projection, the one resolved on its source. */
        val properties: Map<String, Property>,
        override val required: Set<String>? = null,
        override val keepsPresence: Boolean = false,
        /** The entity behind the side: the entity itself or the one a shape or projection reads from; else null. */
        val entity: String? = null,
        /** The union the side is, or null. */
        val union: TypeDecl.Union? = null,
    ) : MappingSide()

    companion object {
        /** Returns the side [reference] of a contract whose references all resolve. */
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
            val name = reference.substringBefore('#')
            val source = sources.loaded.getValue(name) as SourceContent.Document
            val dialect = SchemaDialect.of(contract.sources.getValue(name).kind, source.document.root)
            val schema = Schema(source.document, dialect, listOf(sources.element(reference)!!))
            return External(reference, schema)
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

        /** Returns the side that is the type [reference], with the [properties] [ContractTypes] resolves for it. */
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
                        required = required(type.properties),
                        entity = reference,
                    )
                }
                is TypeDecl.Value -> {
                    Internal(
                        reference = reference,
                        names = type.properties.keys,
                        properties = properties,
                        required = required(type.properties),
                    )
                }
                is TypeDecl.Projection -> {
                    // A projection property is nullable when its path can end in null (ContractTypes).
                    Internal(
                        reference = reference,
                        names = type.paths.keys,
                        properties = properties,
                        required = required(properties),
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

        /** Returns the names of the properties of all variants of [union] together. */
        private fun variantNames(
            union: TypeDecl.Union,
            contract: Contract,
        ): Set<String> {
            val types = ContractTypes(contract)
            return union.variants.values
                .flatMap { types.knownPropertiesOf(it).keys }
                .toSet()
        }

        /** Returns the required [properties] of a contract type: not nullable and without a default (M2.8). */
        private fun required(properties: Map<String, Property>): Set<String> =
            properties.filterValues { !it.nullable && it.default == null }.keys

        /** Returns the entity [name] is, or the one a projection [name] reads from, or null for other types. */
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
