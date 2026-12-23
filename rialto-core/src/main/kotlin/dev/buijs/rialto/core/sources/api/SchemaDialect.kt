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

package dev.buijs.rialto.core.sources.api

import dev.buijs.rialto.core.model.api.SourceKind
import tools.jackson.databind.JsonNode

/**
 * The JSON Schema dialect of the schemas in a source.
 *
 * The dialect decides whether a tool reads a JSON Schema document (K1.14), and whether the keywords next to a `$ref`
 * count (M2.8). Up to draft-07, and so in OpenAPI 3.0, a `$ref` replaces the whole schema it is in. The keywords next
 * to it then do not count.
 *
 * A `jsonschema` source names its dialect with `$schema` at its root. The supported dialects are draft-07, 2019-09 and
 * 2020-12. Without `$schema` the dialect is 2020-12, as in OpenAPI 3.1.
 */
public enum class SchemaDialect {
    DRAFT_07,
    DRAFT_2019_09,
    DRAFT_2020_12,

    /** A `$schema` the tool does not support (`RIALTO-S008`). */
    UNSUPPORTED,
    ;

    /**
     * Whether the keywords next to a `$ref` count, as they do from 2019-09 on.
     *
     * This is also true for [UNSUPPORTED].
     */
    internal val refSiblingsCount: Boolean get() = this != DRAFT_07

    public companion object {
        /** The keyword at the root of a JSON Schema document that names its dialect. */
        internal const val SCHEMA = $$"$schema"

        /**
         * Matches the `$schema` of a supported dialect (K1.14).
         *
         * It may use `http` or `https`, and may end in an empty fragment.
         */
        private val URI = Regex("""https?://json-schema\.org/(draft-07|draft/2019-09|draft/2020-12)/schema#?""")

        /**
         * Returns the dialect that [value], the `$schema` of a document, names.
         *
         * [value] is null when there is no `$schema`, which gives [DRAFT_2020_12]. A value that is not a string gives
         * [UNSUPPORTED], and so does an explicit JSON `null`.
         */
        internal fun named(value: JsonNode?): SchemaDialect {
            if (value == null) {
                return DRAFT_2020_12
            }

            val match = URI.matchEntire(value.asString(""))
            return when (match?.groupValues?.get(1)) {
                "draft-07" -> DRAFT_07
                "draft/2019-09" -> DRAFT_2019_09
                "draft/2020-12" -> DRAFT_2020_12
                else -> UNSUPPORTED
            }
        }

        /**
         * Returns the dialect of the schemas in a document of [kind] with [root].
         *
         * A JSON Schema document names its own dialect. OpenAPI 3.0 and AsyncAPI are read as [DRAFT_07], where the
         * keywords next to a `$ref` do not count (M2.8). Any other document is read as [DRAFT_2020_12].
         */
        public fun of(
            kind: SourceKind,
            root: JsonNode,
        ): SchemaDialect {
            val openApi30 = kind == SourceKind.OPENAPI && root.path("openapi").asString("").startsWith("3.0")
            return when {
                kind == SourceKind.JSONSCHEMA -> named(root.get(SCHEMA))
                openApi30 || kind == SourceKind.ASYNCAPI -> DRAFT_07
                else -> DRAFT_2020_12
            }
        }
    }
}
