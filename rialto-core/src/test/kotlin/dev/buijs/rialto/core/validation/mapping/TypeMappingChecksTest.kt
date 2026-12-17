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

import dev.buijs.rialto.core.validation.InlineContract
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * Tests that the values of each pair of a mapping correspond by their JSON form (M3.13, `RIALTO-P052`).
 *
 * Most cases map one property of the schema `W`, or of the entity `Many`, to the property `v` of the entity `One`,
 * whose type each case sets.
 */
class TypeMappingChecksTest {
    @TempDir
    lateinit var work: Path

    private val contract by lazy { InlineContract(work = work, files = mapOf("api.json" to API)) }

    @TestFactory
    fun `a contract scalar corresponds to the schemas of its row of the table`(): List<DynamicTest> =
        fromWire(
            "boolean" to "bool" to true,
            "boolean" to "str" to false,
            "int32" to "int" to true,
            "int32" to "num" to true,
            "int32" to "float" to false,
            "int32" to "int64Text" to false,
            "int64" to "num" to true,
            "int64" to "double" to false,
            "int64" to "int64Text" to true,
            "int64" to "str" to true,
            "int64" to "uuid" to false,
            "decimal(10,2)" to "decimalText" to true,
            "decimal(10,2)" to "int" to true,
            "decimal(10,2)" to "float" to false,
            "float64" to "double" to true,
            "float64" to "float" to false,
            "string" to "email" to true,
            "string" to "nullable" to true,
            "uuid" to "uuid" to true,
            "uuid" to "str" to true,
            "uuid" to "email" to false,
            "uuid" to "int" to false,
            "date" to "date" to true,
            "date" to "dateTime" to false,
            "time" to "time" to true,
            "localDateTime" to "str" to true,
            "localDateTime" to "dateTime" to false,
            "zonedDateTime" to "dateTime" to false,
            "instant" to "dateTime" to true,
            "offsetDateTime" to "dateTime" to true,
            "duration" to "duration" to true,
            "period" to "duration" to true,
            "bytes" to "byte" to true,
            "bytes" to "binary" to false,
            // A schema without a type holds any value, and a schema with two types holds the values of each.
            "uuid" to "any" to true,
            "int32" to "choice" to true,
            "boolean" to "choice" to false,
        )

    @TestFactory
    fun `values, collections, references and json correspond by their structure`(): List<DynamicTest> =
        fromWire(
            // A value with wraps has the form of its scalar, one without is an object.
            "Ref" to "uuid" to true,
            "Ref" to "int" to false,
            "Box" to "obj" to true,
            "Box" to "str" to false,
            "Box" to "choice" to false,
            "json" to "str" to true,
            // A list is an array of corresponding elements; without items any array.
            "list<string>" to "strings" to true,
            "list<string>" to "list" to true,
            "list<string>" to "numbers" to false,
            "list<string>" to "str" to false,
            "set<uuid>" to "strings" to true,
            // A map is an object of corresponding values; without additionalProperties, or with `true`, any object.
            "map<string, int32>" to "counts" to true,
            "map<string, int32>" to "dict" to true,
            "map<string, int32>" to "open" to true,
            "map<string, string>" to "counts" to false,
            "map<string, int32>" to "strings" to false,
            // A reference is sent as its identity or as the entity; a composite identity is an object.
            "{type: Part, relation: reference}" to "uuid" to true,
            "{type: Part, relation: reference}" to "obj" to true,
            "{type: Part, relation: reference}" to "int" to false,
            "{type: 'list<Part>', relation: reference}" to "strings" to true,
            "{type: Pair, relation: reference}" to "obj" to true,
            "{type: Pair, relation: reference}" to "str" to false,
            // A union of entities is sent as their identity, which they share; a union of values is an object.
            "{type: Either, relation: reference}" to "uuid" to true,
            "{type: Either, relation: reference}" to "int" to false,
            "Either" to "int" to false,
            "Shapes" to "obj" to true,
            "Shapes" to "str" to false,
            // An owned entity is an object.
            "Part" to "obj" to true,
            "Part" to "uuid" to false,
            // A projection is an object.
            "Summary" to "obj" to true,
            "Summary" to "int" to false,
        )

    @TestFactory
    fun `two contract values correspond when equal, as int32 and int64, or as corresponding collections`():
        List<DynamicTest> =
        fromContract(
            "int64" to "i32" to true,
            "int32" to "i64" to true,
            "string" to "uid" to false,
            "decimal(10,2)" to "f64" to false,
            "list<int64>" to "nums" to true,
            "list<string>" to "nums" to false,
            "list<string>" to "text" to false,
            "map<string, int32>" to "scores" to true,
            "map<string, string>" to "scores" to false,
            "map<string, string>" to "texts" to false,
            "string" to "scores" to false,
            "Box" to "box" to true,
            "Box" to "text" to false,
            "json" to "text" to true,
            "{type: Part, relation: reference}" to "uid" to true,
            "{type: Part, relation: reference}" to "box" to true,
            "{type: Part, relation: reference}" to "text" to false,
        )

    @TestFactory
    fun `two schemas correspond by their types, the formats of a string and the items of an array`(): List<DynamicTest> =
        listOf(
            "str" to "email" to true,
            "email" to "str" to true,
            "email" to "uuid" to false,
            "int" to "num" to true,
            "num" to "int" to true,
            "int" to "str" to false,
            "bool" to "bool" to true,
            "obj" to "counts" to true,
            "any" to "str" to true,
            "str" to "any" to true,
            "strings" to "list" to true,
            "list" to "strings" to true,
            "strings" to "numbers" to false,
            "nested" to "strings" to false,
        ).let { pairs ->
            contract.cases(
                pairs.associate { (names, valid) ->
                    val (target, source) = names
                    TYPES +
                        """
                        mappings:
                          - source: $W
                            target: $W
                            direction: toTarget
                            properties: {$target: {source: $source}}
                            # An enum is mapped by M3.5, which asks for a converter.
                            ignore: [enum]
                        """.trimIndent() to expected(valid, "/mappings/0/properties/$target")
                },
            )
        }

    @TestFactory
    fun `a converter, a path that does not resolve and a property of a shape are checked as they are sent`():
        List<DynamicTest> =
        contract.cases(
            mapOf(
                // A converter converts toward its direction; the other direction is still checked.
                one("string", "{v: {source: int, converter: {toTarget: show}}}") to emptyList(),
                one("string", "{v: {source: int, converter: {toSource: show}}}", "both") to
                    listOf("RIALTO-P052 /mappings/0/properties/v"),
                one("string", "{v: {source: int, converter: {toTarget: show, toSource: read}}}", "both") to
                    emptyList(),
                // A path inside a schema property that declares no such property has no known form.
                one("Box", "{v.name: {source: obj.nope}}") to emptyList(),
                shape(owner = "uuid", items = "parts") to emptyList(),
                shape(owner = "obj", items = "strings") to
                    listOf("RIALTO-P052 /mappings/0/properties/owner", "RIALTO-P052 /mappings/0/properties/items"),
            ),
        )

    @Test
    fun `the message names both sides and their forms`() {
        // when
        val messages =
            contract.messages(one("map<string, int32>", "{v: {source: int32}}")) +
                contract.messages(one("list<Box>", "{v: {source: email}}"))

        // then
        assertThat(messages).containsExactly(
            "'v' of One is a map of int32, which does not correspond to an integer schema with format int32, " +
                "'int32' of $W",
            "'v' of One is a list of an object, which does not correspond to a string schema with format email, " +
                "'email' of $W",
        )
    }

    private fun fromWire(vararg cases: Pair<Pair<String, String>, Boolean>): List<DynamicTest> =
        contract.cases(
            cases.associate { (names, valid) ->
                val (type, source) = names
                one(type, "{v: {source: $source}}") to expected(valid, "/mappings/0/properties/v")
            },
        )

    private fun fromContract(vararg cases: Pair<Pair<String, String>, Boolean>): List<DynamicTest> =
        contract.cases(
            cases.associate { (names, valid) ->
                val (type, source) = names
                one(type, "{v: {source: $source}}", source = "Many") to expected(valid, "/mappings/0/properties/v")
            },
        )

    private fun expected(
        valid: Boolean,
        pointer: String,
    ) = if (valid) emptyList() else listOf("RIALTO-P052 $pointer")

    /** A contract that maps [properties] of [source] to `One`, whose `v` has [type]: a type, or a property in braces. */
    private fun one(
        type: String,
        properties: String,
        direction: String = "toTarget",
        source: String = W,
    ): String {
        val property =
            if (type.startsWith("{")) {
                type.dropLast(1) + ", nullable: true}"
            } else {
                "{type: '$type', nullable: true}"
            }

        return "$TYPES  One: {kind: entity, identity: [id], properties: {id: {type: uuid}, v: $property}}\n" +
            """
            mappings:
              - source: $source
                target: One
                direction: $direction
                properties: $properties
            """.trimIndent()
    }

    /** A contract that maps the schema `W` to a create command whose owner is sent as identity, and items as command. */
    private fun shape(
        owner: String,
        items: String,
    ) = TYPES +
        """
          Holder:
            kind: entity
            identity: [id]
            properties:
              id: {type: uuid}
              owner: {type: Part, relation: reference}
              items: {type: 'list<Part>', relation: owned}
        shapes:
          CreatePart: {source: Part, command: create, properties: {id: {role: caller}}}
          CreateHolder:
            source: Holder
            command: create
            properties:
              id: {role: caller}
              owner: {role: caller, as: identity}
              items: {role: caller, as: command, shape: CreatePart}
        mappings:
          - source: $W
            target: CreateHolder
            direction: toTarget
            properties: {id: {source: uuid}, owner: {source: $owner}, items: {source: $items}}
          - source: $W
            target: CreatePart
            direction: toTarget
            properties: {id: {source: uuid}}
        """.trimIndent()

    private companion object {
        const val W = "api#/components/schemas/W"

        const val TYPES = """
sources:
  api: {kind: openapi, path: api.json, version: 1.0.0, status: current}
types:
  Ref: {kind: value, wraps: uuid}
  Box: {kind: value, properties: {name: {type: string}}}
  Part: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
  Unit: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
  Either: {kind: union, discriminator: kind, variants: {part: Part, unit: Unit}}
  Summary: {kind: projection, source: Part, properties: [id]}
  Lid: {kind: value, properties: {size: {type: int32}}}
  Shapes: {kind: union, discriminator: kind, variants: {box: Box, lid: Lid}}
  Pair: {kind: entity, identity: [a, b], properties: {a: {type: uuid}, b: {type: string}}}
  Many:
    kind: entity
    identity: [id]
    properties:
      id: {type: uuid}
      i32: {type: int32}
      i64: {type: int64}
      f64: {type: float64}
      text: {type: string}
      uid: {type: uuid}
      nums: {type: 'list<int32>'}
      texts: {type: 'list<string>'}
      scores: {type: 'map<string, int32>'}
      box: {type: Box}
"""

        const val API = """
{
  "openapi": "3.1.0",
  "info": {"title": "api", "version": "1.0.0"},
  "paths": {},
  "components": {
    "schemas": {
      "W": {
        "type": "object",
        "properties": {
          "id": {"type": "string", "format": "uuid"},
          "str": {"type": "string"},
          "uuid": {"type": "string", "format": "uuid"},
          "email": {"type": "string", "format": "email"},
          "dateTime": {"type": "string", "format": "date-time"},
          "date": {"type": "string", "format": "date"},
          "time": {"type": "string", "format": "time"},
          "duration": {"type": "string", "format": "duration"},
          "byte": {"type": "string", "format": "byte"},
          "binary": {"type": "string", "format": "binary"},
          "int64Text": {"type": "string", "format": "int64"},
          "decimalText": {"type": "string", "format": "decimal"},
          "int": {"type": "integer"},
          "int32": {"type": "integer", "format": "int32"},
          "num": {"type": "number"},
          "float": {"type": "number", "format": "float"},
          "double": {"type": "number", "format": "double"},
          "bool": {"type": "boolean"},
          "obj": {"type": "object", "properties": {}},
          "any": {},
          "nullable": {"type": ["string", "null"]},
          "choice": {"type": ["string", "integer"]},
          "enum": {"type": "string", "enum": ["a", "b"]},
          "strings": {"type": "array", "items": {"type": "string"}},
          "numbers": {"type": "array", "items": {"type": "number"}},
          "list": {"type": "array"},
          "nested": {"type": "array", "items": {"type": "array", "items": {"type": "string"}}},
          "parts": {"type": "array", "items": {"type": "object", "properties": {"id": {"type": "string"}}}},
          "counts": {"type": "object", "additionalProperties": {"type": "integer"}},
          "dict": {"type": "object"},
          "open": {"type": "object", "additionalProperties": true}
        }
      }
    }
  }
}
"""
    }
}
