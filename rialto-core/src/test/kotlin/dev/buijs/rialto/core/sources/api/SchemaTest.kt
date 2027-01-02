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

import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.core.document.api.LocatedDocument
import dev.buijs.rialto.core.document.existing
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.databind.node.ObjectNode
import java.nio.file.Path

/** Tests that [Schema] combines all schemas that apply to a value, per dialect and in any order. */
class SchemaTest {
    @Test
    fun `the keywords next to a ref count from 2019-09 on, and not in draft-07`() {
        // expect
        assertThat(holder(SchemaDialect.DRAFT_2020_12).enumOf("narrowed")).containsExactly("a")
        assertThat(holder(SchemaDialect.DRAFT_2020_12).enumOf("plain")).containsExactly("a", "b")
        assertThat(holder(SchemaDialect.DRAFT_07).enumOf("narrowed")).containsExactly("a", "b")
    }

    @Test
    fun `an enum next to a ref narrows the enum it points at, and never widens it`() {
        // expect: b and c are no values of Code with only a and b, whatever the schema next to its ref lists
        assertThat(holder(SchemaDialect.DRAFT_2020_12).enumOf("widened")).containsExactly("a", "b")
        assertThat(holder(SchemaDialect.DRAFT_2020_12).enumOf("apart")).isEmpty()
    }

    @Test
    fun `a property that the schemas of an allOf declare has what all of them admit, in either order`() {
        // given
        val plainFirst = schema("PlainFirst")
        val enumFirst = schema("EnumFirst")

        // expect
        listOf(plainFirst, enumFirst).forEach { composed ->
            assertThat(composed.enumOf("code")).containsExactly("a")
            assertThat(composed.properties.getValue("code").types).containsExactly("string")
            assertThat(composed.properties.getValue("code").nullable).isFalse()
            assertThat(composed.properties.keys).containsExactlyInAnyOrder("code", "extra")
            assertThat(composed.required).containsExactlyInAnyOrder("code", "extra")
        }
    }

    @Test
    fun `an allOf in the schema of a property applies as well`() {
        // given
        val schema = holder(SchemaDialect.DRAFT_2020_12)

        // expect
        assertThat(schema.enumOf("composed")).containsExactly("a")
        assertThat(schema.properties.getValue("composed").types).containsExactly("string")
    }

    @Test
    fun `the types are those every schema admits, and none without a type`() {
        // given
        val schema = holder(SchemaDialect.DRAFT_2020_12)

        // expect
        assertThat(schema.properties.getValue("listed").types).containsExactly("string")
        assertThat(schema.properties.getValue("clash").types).isEmpty()
        assertThat(schema.properties.getValue("any").types).isNull()
        assertThat(schema.properties.getValue("any").enum).isNull()
    }

    @Test
    fun `a schema admits null through a type list, nullable or a oneOf with null, also behind a ref`() {
        // given
        val schema = holder(SchemaDialect.DRAFT_2020_12)

        // expect
        assertThat(
            listOf("narrowed", "listed", "flagged", "either").map { schema.properties.getValue(it).nullable },
        ).containsExactly(false, true, true, true)
    }

    @Test
    fun `the type null without quotes in YAML is the type null (M2_8)`() {
        // given
        val document =
            LocatedDocument(
                file = Path.of("s.yaml"),
                root =
                    ContractMapper.yaml.readTree(
                        $$"""
                        $defs:
                          Code: {type: string}
                          Either: {oneOf: [{$ref: "#/$defs/Code"}, {type: null}]}
                          Listed: {type: [string, null]}
                        """.trimIndent(),
                    ) as ObjectNode,
                positions = emptyMap(),
            )

        // when
        val schemas =
            listOf("Either", "Listed").map {
                Schema(document, SchemaDialect.DRAFT_2020_12, listOf(document.existing($$"/$defs/$$it")))
            }

        // then
        assertThat(schemas.map { it.nullable }).containsOnly(true)
        assertThat(schemas.map { it.types }).containsOnly(setOf("string"))
    }

    @Test
    fun `a schema admits no null when another schema that applies has a type without it`() {
        // given
        val schema = holder(SchemaDialect.DRAFT_2020_12)

        // expect: Code is a string, so null next to its ref or beside it in an allOf admits none
        assertThat(schema.properties.getValue("refused").nullable).isFalse()
        assertThat(schema.properties.getValue("refusedInAllOf").nullable).isFalse()
        // and a type next to the form of a nullable reference refuses the null of that form
        assertThat(schema.properties.getValue("typedEither").nullable).isFalse()
    }

    @Test
    fun `nullable next to an allOf of one schema is the nullable reference of OpenAPI 3_0, and not with more schemas`() {
        // given
        val schema = holder(SchemaDialect.DRAFT_07)
        val flagged = schema.properties.getValue("flaggedRef")

        // expect: Code applies to a value that is not null, and the whole admits null
        assertThat(flagged.nullable).isTrue()
        assertThat(flagged.types).containsExactly("string")
        assertThat(schema.properties.getValue("flaggedTwo").nullable).isFalse()
    }

    @Test
    fun `a nullable reference of OpenAPI 3_0 to a union is that union, and a schema that adds to it is not (M2_8)`() {
        // given
        val reference = schema("MaybePet")
        val variant = schema("NullableCat")

        // expect
        assertThat(reference.union).isTrue()
        assertThat(reference.nullable).isTrue()
        assertThat(reference.discriminators).containsExactly("kind")
        assertThat(variant.union).isFalse()
        assertThat(variant.properties.keys).containsExactly("lives")
        assertThat(variant.discriminatorValues()).containsExactlyInAnyOrder("cat", "dog")
    }

    @Test
    fun `the schema behind a nullable reference applies to a value that is not null only`() {
        // given
        val either = holder(SchemaDialect.DRAFT_2020_12).properties.getValue("either")

        // expect
        assertThat(either.types).containsExactly("string")
        assertThat(either.enum?.map { it.asString() }).containsExactly("a", "b")
        assertThat(either.nullable).isTrue()
    }

    @Test
    fun `a schema that is reached as nullable and as not null applies both ways`() {
        // given: Code behind a nullable reference, and in an allOf, where it applies to null too
        val twice = holder(SchemaDialect.DRAFT_2020_12).properties.getValue("twice")

        // expect
        assertThat(twice.nullable).isFalse()
        assertThat(twice.types).containsExactly("string")
    }

    @Test
    fun `a ref to a boolean schema stands for that schema, also with keywords next to it`() {
        // given
        val any = holder(SchemaDialect.DRAFT_2020_12).properties.getValue("any")

        // expect
        assertThat(any.properties).isEmpty()
        assertThat(any.nullable).isFalse()
    }

    @Test
    fun `an anyOf of one schema and a oneOf of null together are not the form of a nullable reference`() {
        // given
        val schema = holder(SchemaDialect.DRAFT_2020_12)

        // expect
        assertThat(schema.properties.getValue("both").nullable).isFalse()
        assertThat(schema.properties.getValue("both").enum).isNull()
    }

    @Test
    fun `a property leads to the properties of every schema that applies, and a ref that goes round ends`() {
        // given
        val next = schema("Node").properties.getValue("next")

        // expect
        val label =
            next.properties
                .getValue("next")
                .properties
                .getValue("label")
        assertThat(label.types).containsExactly("string")
        assertThat(schema("Loop").properties).isEmpty()
    }

    @Test
    fun `the discriminator values are those of every mapping, and none without one`() {
        // expect
        assertThat(schema("Pet").discriminatorValues()).containsExactlyInAnyOrder("cat", "dog")
        assertThat(schema("Cat").discriminatorValues()).containsExactlyInAnyOrder("cat", "dog", "lion")
        assertThat(schema("Node").discriminatorValues()).isNull()
    }

    @Test
    fun `a property names the schema that each of its declarations points at, and none when one is inline or apart`() {
        // given
        val holder = holder(SchemaDialect.DRAFT_2020_12)

        // expect
        assertThat(
            holder.properties
                .getValue("plain")
                .named
                ?.reference,
        ).isEqualTo($$"#/$defs/Code")
        assertThat(
            holder.properties
                .getValue("either")
                .named
                ?.reference,
        ).isEqualTo($$"#/$defs/Code")
        assertThat(holder.properties.getValue("flagged").named).isNull()
        assertThat(
            schema("Twice")
                .properties
                .getValue("p")
                .named
                ?.reference,
        ).isEqualTo($$"#/$defs/Code")
        assertThat(schema("Apart").properties.getValue("p").named).isNull()
        assertThat(schema("HalfInline").properties.getValue("p").named).isNull()
    }

    private fun holder(dialect: SchemaDialect) = schema("Holder", dialect)

    private fun schema(
        name: String,
        dialect: SchemaDialect = SchemaDialect.DRAFT_2020_12,
    ) = Schema(DOCUMENT, dialect, listOf(DOCUMENT.existing($$"/$defs/$$name")))

    private fun Schema.enumOf(property: String) = properties.getValue(property).enum?.map { it.asString() }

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
                            "widened": {"$ref": "#/$defs/Code", "enum": ["a", "b", "c"]},
                            "apart": {"$ref": "#/$defs/Code", "enum": ["c"]},
                            "plain": {"$ref": "#/$defs/Code"},
                            "composed": {"allOf": [{"$ref": "#/$defs/Code"}, {"enum": ["a"]}]},
                            "listed": {"$ref": "#/$defs/Maybe"},
                            "clash": {"$ref": "#/$defs/Maybe", "type": "integer"},
                            "flagged": {"type": "string", "nullable": true},
                            "either": {"oneOf": [{"$ref": "#/$defs/Code"}, {"type": "null"}]},
                            "refused": {"$ref": "#/$defs/Code", "type": ["string", "null"]},
                            "refusedInAllOf": {"allOf": [{"$ref": "#/$defs/Code"}, {"type": ["string", "null"]}]},
                            "flaggedRef": {"nullable": true, "allOf": [{"$ref": "#/$defs/Code"}]},
                            "flaggedTwo": {"nullable": true, "allOf": [{"$ref": "#/$defs/Code"}, {"enum": ["a"]}]},
                            "typedEither": {"type": "string", "oneOf": [{"$ref": "#/$defs/Code"}, {"type": "null"}]},
                            "twice": {
                              "oneOf": [{"$ref": "#/$defs/Code"}, {"type": "null"}],
                              "allOf": [{"$ref": "#/$defs/Code"}]
                            },
                            "any": {"$ref": "#/$defs/Any", "description": "anything"},
                            "both": {"anyOf": [{"$ref": "#/$defs/Code"}], "oneOf": [{"type": "null"}]}
                          }},
                          "PlainFirst": {"allOf": [
                            {"required": ["extra"], "properties": {"code": {"type": "string"}, "extra": {}}},
                            {"required": ["code"], "properties": {"code": {"type": "string", "enum": ["a"]}}}
                          ]},
                          "EnumFirst": {"allOf": [
                            {"required": ["code"], "properties": {"code": {"type": "string", "enum": ["a"]}}},
                            {"required": ["extra"], "properties": {"code": {"type": "string"}, "extra": {}}}
                          ]},
                          "Node": {"type": "object", "properties": {
                            "label": {"type": "string"},
                            "next": {"oneOf": [{"$ref": "#/$defs/Node"}, {"type": "null"}]}
                          }},
                          "Loop": {"$ref": "#/$defs/Loop"},
                          "Twice": {"allOf": [
                            {"properties": {"p": {"$ref": "#/$defs/Code"}}},
                            {"properties": {"p": {"$ref": "#/$defs/Code"}}}
                          ]},
                          "Apart": {"allOf": [
                            {"properties": {"p": {"$ref": "#/$defs/Code"}}},
                            {"properties": {"p": {"$ref": "#/$defs/Maybe"}}}
                          ]},
                          "HalfInline": {"allOf": [
                            {"properties": {"p": {"$ref": "#/$defs/Code"}}},
                            {"properties": {"p": {"type": "string"}}}
                          ]},
                          "Pet": {"discriminator": {"propertyName": "kind", "mapping": {"cat": "x", "dog": "y"}}},
                          "MaybePet": {
                            "type": "object",
                            "nullable": true,
                            "description": "A pet or none",
                            "x-note": 1,
                            "allOf": [{"$ref": "#/$defs/Pet"}]
                          },
                          "NullableCat": {
                            "nullable": true,
                            "allOf": [{"$ref": "#/$defs/Pet"}],
                            "properties": {"lives": {"type": "integer"}}
                          },
                          "Cat": {
                            "allOf": [{"$ref": "#/$defs/Pet"}],
                            "discriminator": {"propertyName": "kind", "mapping": {"lion": "z"}}
                          }
                        }}
                        """,
                    ) as ObjectNode,
                positions = emptyMap(),
            )
    }
}
