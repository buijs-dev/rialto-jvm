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

package dev.buijs.rialto.core.sources

import dev.buijs.rialto.core.document.api.LocatedDocument
import dev.buijs.rialto.core.sources.api.Schema
import dev.buijs.rialto.core.sources.api.SchemaDialect
import tools.jackson.databind.JsonNode

/**
 * Finds the unions in an OpenAPI or AsyncAPI [document] that a schema is a variant of (M3.10).
 *
 * A union is a schema under `components/schemas` that declares a `discriminator`. The document always states which
 * schemas are its variants, in one of these ways:
 * - the `discriminator.mapping` of the union names the schema
 * - the `oneOf` or `anyOf` of the union points at the schema
 * - the `allOf` of the schema leads to the union
 *
 * Similar names do not make a schema a variant, and neither does a property with the name of the discriminator.
 */
internal class SchemaVariants(
    private val document: LocatedDocument,
    private val dialect: SchemaDialect,
) {
    /**
     * Returns the discriminator property names of the unions that [node], a schema in the document, is a variant of.
     */
    fun discriminatorsOf(node: JsonNode): Set<String> {
        val variant = Schema(document, dialect, listOf(node))
        return document.root
            .path(COMPONENTS)
            .path(SCHEMAS)
            .values()
            .map { Schema(document, dialect, listOf(it)) }
            // A schema that only points at a union, or that a union only points at, is that union itself.
            .filter { union -> !meet(union.itself, variant.itself) }
            .filter { union -> meet(union.variants, variant.itself) || meet(union.itself, variant.nodes) }
            .flatMap { it.discriminators }
            .toSet()
    }

    /**
     * Returns whether [some] and [others] share an element. Only the same node of the document counts, not an equal
     * one.
     */
    private fun meet(
        some: List<JsonNode>,
        others: List<JsonNode>,
    ): Boolean = some.any { one -> others.any { it === one } }

    private companion object {
        const val COMPONENTS = "components"
        const val SCHEMAS = "schemas"
    }
}
