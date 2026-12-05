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

import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.core.document.LocatedDocument
import dev.buijs.rialto.core.sources.SchemaDialect
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.databind.node.ObjectNode
import java.nio.file.Path

/** [ExternalSchema]: what a property schema stands for, per dialect, and whether it admits null. */
class ExternalSchemaTest {
    @Test
    fun `the keywords next to a ref count from 2019-09 on, and not in draft-07`() {
        // expect
        assertThat(holder(SchemaDialect.DRAFT_2020_12).enumOf("narrowed")).containsExactly("a")
        assertThat(holder(SchemaDialect.DRAFT_2020_12).enumOf("plain")).containsExactly("a", "b")
        assertThat(holder(SchemaDialect.DRAFT_07).enumOf("narrowed")).containsExactly("a", "b")
    }

    @Test
    fun `a schema admits null through a type list, nullable or a oneOf with null, also behind a ref`() {
        // given
        val schema = holder(SchemaDialect.DRAFT_2020_12)

        // expect
        assertThat(
            listOf("narrowed", "listed", "flagged", "either").map { schema.nullable(schema.properties.getValue(it)) },
        ).containsExactly(false, true, true, true)
    }

    @Test
    fun `a ref to a boolean schema stands for that schema, also with keywords next to it`() {
        // given
        val schema = holder(SchemaDialect.DRAFT_2020_12)

        // when
        val resolved = schema.resolve(schema.properties.getValue("any"))

        // then
        assertThat(resolved.isBoolean).isTrue()
    }

    @Test
    fun `an anyOf of one schema and a oneOf of null together are not the form of a nullable reference`() {
        // given
        val schema = holder(SchemaDialect.DRAFT_2020_12)

        // expect
        assertThat(schema.nullable(schema.properties.getValue("both"))).isFalse()
        assertThat(schema.enumOf("both")).isEmpty()
    }

    private fun holder(dialect: SchemaDialect) = ExternalSchema(DOCUMENT, dialect, DOCUMENT.at($$"/$defs/Holder")!!)

    private fun ExternalSchema.enumOf(property: String) =
        resolve(properties.getValue(property)).path("enum").values().map { it.asString() }

    private companion object {
        val DOCUMENT =
            LocatedDocument(
                file = Path.of("s.json"),
                root =
                    ContractMapper.json.readTree(
                        $$"""
                        {"$defs": {
                          "Any": true,
                          "Code": {"type": "string", "enum": ["a", "b"]},
                          "Maybe": {"type": ["string", "null"]},
                          "Holder": {"type": "object", "properties": {
                            "narrowed": {"$ref": "#/$defs/Code", "enum": ["a"]},
                            "plain": {"$ref": "#/$defs/Code"},
                            "listed": {"$ref": "#/$defs/Maybe"},
                            "flagged": {"type": "string", "nullable": true},
                            "either": {"oneOf": [{"$ref": "#/$defs/Code"}, {"type": "null"}]},
                            "any": {"$ref": "#/$defs/Any", "description": "anything"},
                            "both": {"anyOf": [{"$ref": "#/$defs/Code"}], "oneOf": [{"type": "null"}]}
                          }}
                        }}
                        """,
                    ) as ObjectNode,
                positions = emptyMap(),
            )
    }
}
