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

package dev.buijs.rialto.core.validation.mapping

import dev.buijs.rialto.core.model.Contract
import dev.buijs.rialto.core.model.Property
import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.core.model.UpdateStrategy
import dev.buijs.rialto.core.sources.LoadedSource
import dev.buijs.rialto.core.sources.SchemaDialect
import dev.buijs.rialto.core.sources.Sources
import dev.buijs.rialto.core.validation.ContractTypes
import tools.jackson.databind.JsonNode

/**
 * One side of a mapping entry, `source` or `target`: a contract type or shape, or a schema in a source.
 *
 * @property reference the side as the entry names it
 * @property names the names of its properties
 * @property required the properties it requires (M2.8): of an external schema those in `required`, of a contract
 *   entity, value or projection those that are not nullable and have no default; null for a shape or a union, whose
 *   coverage generators check
 */
internal sealed class MappingSide {
    abstract val reference: String
    abstract val names: Set<String>
    abstract val required: Set<String>?

    /** Whether the side keeps presence, absent apart from null (M3.11): an external schema or a partial shape. */
    abstract val keepsPresence: Boolean

    /** A schema in an OpenAPI, AsyncAPI or JSON Schema document. */
    class External(
        override val reference: String,
        val schema: ExternalSchema,
    ) : MappingSide() {
        override val names: Set<String> = schema.properties.keys
        override val required: Set<String> = schema.required
        override val keepsPresence: Boolean = true

        /** The schema at the dotted [path], each name resolved through `$ref`, or null when one is missing. */
        fun at(path: String): JsonNode? = schema.at(path)
    }

    /** A type or shape of the contract. */
    class Internal(
        override val reference: String,
        override val names: Set<String>,
        override val required: Set<String>?,
        override val keepsPresence: Boolean,
        /** The declaration of each property, the one of its source for a shape or projection. */
        val properties: Map<String, Property>,
        /** The entity behind the side: the entity itself, or the source of a shape or projection; null for others. */
        val entity: String?,
        /** The union the side is, or null. */
        val union: TypeDecl.Union?,
    ) : MappingSide()

    companion object {
        /** The side [reference] of a contract whose references all resolve. */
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
            val source = sources.loaded.getValue(name) as LoadedSource.Document
            val dialect = SchemaDialect.of(contract.sources.getValue(name).kind, source.document.root)
            val schema = ExternalSchema(source.document, dialect, sources.element(reference)!!)
            return External(reference, schema)
        }

        private fun internal(
            reference: String,
            contract: Contract,
        ): Internal {
            val types = ContractTypes(contract)
            val properties = types.propertiesOf(reference).orEmpty()
            val shape = contract.shapes[reference]
            if (shape != null) {
                val partial = shape.partial || shape.strategy == UpdateStrategy.MERGE_PATCH
                return Internal(
                    reference = reference,
                    names = shape.properties.keys,
                    required = null,
                    keepsPresence = partial,
                    properties = properties.filterKeys { it in shape.properties },
                    entity = entityOf(shape.source, contract),
                    union = null,
                )
            }

            return when (val type = contract.types.getValue(reference)) {
                is TypeDecl.Entity -> {
                    Internal(
                        reference = reference,
                        names = type.properties.keys,
                        required = required(type.properties),
                        keepsPresence = false,
                        properties = properties,
                        entity = reference,
                        union = null,
                    )
                }
                is TypeDecl.Value -> {
                    Internal(
                        reference = reference,
                        names = type.properties.keys,
                        required = required(type.properties),
                        keepsPresence = false,
                        properties = properties,
                        entity = null,
                        union = null,
                    )
                }
                is TypeDecl.Projection -> {
                    // A projection property is nullable when its path can end in null (ContractTypes).
                    Internal(
                        reference = reference,
                        names = type.paths.keys,
                        required = required(properties),
                        keepsPresence = false,
                        properties = properties,
                        entity = entityOf(type.source, contract),
                        union = null,
                    )
                }
                is TypeDecl.Union -> {
                    val names =
                        type.variants.values
                            .flatMap { types.propertiesOf(it).orEmpty().keys }
                            .toSet()
                    Internal(
                        reference = reference,
                        names = names + type.discriminator,
                        required = null,
                        keepsPresence = false,
                        properties = properties,
                        entity = null,
                        union = type,
                    )
                }
                is TypeDecl.Enum -> {
                    Internal(
                        reference = reference,
                        names = emptySet(),
                        required = null,
                        keepsPresence = false,
                        properties = emptyMap(),
                        entity = null,
                        union = null,
                    )
                }
            }
        }

        /** Required in a contract entity, value or projection: not nullable and without a default (M2.8). */
        private fun required(properties: Map<String, Property>): Set<String> =
            properties.filterValues { !it.nullable && it.default == null }.keys

        /** The entity [name] is, or that a projection [name] reads from; null for other types. */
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
