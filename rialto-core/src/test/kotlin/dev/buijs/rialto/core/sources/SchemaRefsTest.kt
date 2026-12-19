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

import dev.buijs.rialto.core.api.document.LocatedDocument
import dev.buijs.rialto.core.api.model.SourceKind
import dev.buijs.rialto.core.api.sources.SchemaDialect
import dev.buijs.rialto.core.document.ContractMapper
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.databind.node.ObjectNode
import java.nio.file.Path

/** What a reference into a schema document reaches that a tool does not follow (K1.12), and the dialect (K1.14). */
class SchemaRefsTest {
    @Test
    fun `a ref within the document is followed once, one to nothing is dangling, and any other form is reported`() {
        // given
        val document =
            document(
                json = $$"""
                {"$id": "root.json", "$defs": {
                  "A": {"allOf": [{"$ref": "#/$defs/B"}, {"$ref": "#/$defs/B"}, {"$ref": "#/$defs/Gone"}]},
                  "B": {"properties": {"$id": {"type": "string"}, "self": {"$ref": "#"}}},
                  "C": {"$ref": "other.json", "items": {"$recursiveRef": "#"}, "$id": "c.json"}
                }}
                """,
            )

        // when
        val fromA = SchemaRefs.reached(document, $$"/$defs/A")
        val fromC = SchemaRefs.reached(document, $$"/$defs/C")

        // then: from A the root is reached through B, and so C; and Gone is not there
        assertThat(fromA).isEqualTo(listOf(SchemaRefs.Finding.Dangling($$"/$defs/A/allOf/2", $$"#/$defs/Gone")) + fromC)
        assertThat(fromC.map { "${it.pointer} ${it.keyword} ${it.value}" }).containsExactly(
            $$"/$defs/C $ref other.json",
            $$"/$defs/C/items $recursiveRef #",
            $$"/$defs/C $id c.json",
        )
        assertThat(SchemaRefs.reached(document, "/nope")).isEmpty()
        assertThat(SchemaRefs.target("#")).isEmpty()
        assertThat(SchemaRefs.target("#/a")).isEqualTo("/a")
        assertThat(SchemaRefs.target("a.json#/a")).isNull()
    }

    @Test
    fun `a ref is percent-encoded, as a URI fragment is, and one that is encoded wrong points at nothing`() {
        // given
        val document =
            document(
                json = $$"""
                {"My Type": {"$ref": "other.json"}, "a/b": {"é+%zz": {"$ref": "#/gone"}}, "%zz": {}, "A": [
                  {"$ref": "#/My%20Type"}, {"$ref": "#%2Fa~1b/%C3%A9+%25zz"}, {"$ref": "#/a~1b/%c3%a9+%25zz"},
                  {"$ref": "#/%zz"}, {"$ref": "#/%2"}
                ]}
                """,
            )

        // when
        val found = SchemaRefs.reached(document, "/A")

        // then
        assertThat(found).containsExactly(
            SchemaRefs.Finding.Unsupported("/A/1", $$"$ref", "#%2Fa~1b/%C3%A9+%25zz"),
            SchemaRefs.Finding.Dangling("/A/3", "#/%zz"),
            SchemaRefs.Finding.Dangling("/A/4", "#/%2"),
            SchemaRefs.Finding.Unsupported("/My Type", $$"$ref", "other.json"),
            SchemaRefs.Finding.Dangling("/a~1b/é+%zz", "#/gone"),
        )
        assertThat(SchemaRefs.target("#/a%20b+c")).isEqualTo("/a b+c")
        assertThat(SchemaRefs.target("#/a%2")).isNull()
    }

    @Test
    fun `data is no schema, but a property or a response named like data is`() {
        // given: a ref in a default, an example and an enum, and a property and a response named default
        val document =
            document(
                json = $$"""
                {"$defs": {"A": {
                  "default": {"$ref": "x.json"}, "examples": [{"$ref": "x.json"}], "enum": [{"$ref": "x.json"}],
                  "properties": {"default": {"$ref": "y.json"}},
                  "responses": {"default": {"$ref": "z.json"}}
                }}}
                """,
            )

        // when
        val found = SchemaRefs.reached(document, $$"/$defs/A")

        // then
        assertThat(found.map { it.value }).containsExactly("y.json", "z.json")
        assertThat(found.map { it.keyword }).containsOnly($$"$ref")
    }

    @Test
    fun `the dialect comes from the schema of a jsonschema source, and from the version of an openapi one`() {
        // given
        val names =
            listOf(
                null,
                "http://json-schema.org/draft-07/schema#",
                "https://json-schema.org/draft/2019-09/schema",
                "https://json-schema.org/draft/2020-12/schema#",
                "https://json-schema.org/draft/2099-01/schema",
            )

        // when
        val dialects = names.map { SchemaDialect.named(it?.let(ContractMapper.json::valueToTree)) }

        // then
        assertThat(dialects).containsExactly(
            SchemaDialect.DRAFT_2020_12,
            SchemaDialect.DRAFT_07,
            SchemaDialect.DRAFT_2019_09,
            SchemaDialect.DRAFT_2020_12,
            SchemaDialect.UNSUPPORTED,
        )
        assertThat(dialects.map { it.refSiblingsCount }).containsExactly(true, false, true, true, true)
        val openApi30 = ContractMapper.json.readTree("""{"openapi": "3.0.3"}""")
        val openApi31 = ContractMapper.json.readTree("""{"openapi": "3.1.0"}""")
        val schema = ContractMapper.json.readTree($$"""{"$schema": "http://json-schema.org/draft-07/schema"}""")
        assertThat(SchemaDialect.of(SourceKind.OPENAPI, openApi30)).isEqualTo(SchemaDialect.DRAFT_07)
        assertThat(SchemaDialect.of(SourceKind.OPENAPI, openApi31)).isEqualTo(SchemaDialect.DRAFT_2020_12)
        assertThat(SchemaDialect.of(SourceKind.ASYNCAPI, openApi31)).isEqualTo(SchemaDialect.DRAFT_07)
        assertThat(SchemaDialect.of(SourceKind.JSONSCHEMA, schema)).isEqualTo(SchemaDialect.DRAFT_07)
    }

    private fun document(json: String) =
        LocatedDocument(Path.of("s.json"), ContractMapper.json.readTree(json) as ObjectNode, emptyMap())
}
