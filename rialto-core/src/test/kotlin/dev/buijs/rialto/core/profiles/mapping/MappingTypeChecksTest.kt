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

import dev.buijs.rialto.core.document.ContractMapper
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
 * Most cases map to the property `v` of the entity `One`, whose type each case sets. The source is a property of the
 * schema `W` or of the entity `Many`. The entry ignores every other property, so that each one has a name (M2.11).
 */
class MappingTypeChecksTest {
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
            // M3.13: the formats of the OpenAPI registry without an offset; format: time and date-time have one.
            "localTime" to "timeLocal" to true,
            "localTime" to "str" to true,
            "localTime" to "time" to false,
            "localTime" to "dateTimeLocal" to false,
            "localDateTime" to "dateTimeLocal" to true,
            "localDateTime" to "str" to true,
            "localDateTime" to "dateTime" to false,
            "localDateTime" to "timeLocal" to false,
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
            // A schema that admits only null leaves nothing to convert (M3.12 checks the null); one whose types
            // contradict admits no value.
            "string" to "nullOnly" to true,
            "list<string>" to "nulls" to true,
            "string" to "never" to false,
            // No value fits this schema, so not even json does. One that admits null only does take json.
            "json" to "never" to false,
            "json" to "nullOnly" to true,
            // A number admits every integer, so together they admit the integers.
            "int32" to "whole" to true,
            "string" to "whole" to false,
        )

    @TestFactory
    fun `values, collections, references and json correspond by their structure`(): List<DynamicTest> =
        fromWire(
            // A value with wraps has the form of its scalar, one without is an object, which an inline schema
            // cannot be: it has no mapping of its own (M3.13).
            "Ref" to "uuid" to true,
            "Ref" to "int" to false,
            "Box" to "obj" to false,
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
            // A reference is sent as its identity or as the entity, which an inline schema cannot be: it has no
            // mapping of its own (M3.13). A composite identity is sent as the entity, which maps so too.
            "{type: Part, relation: reference}" to "uuid" to true,
            "{type: Part, relation: reference}" to "obj" to false,
            "{type: Part, relation: reference}" to "int" to false,
            "{type: 'list<Part>', relation: reference}" to "strings" to true,
            "{type: Pair, relation: reference}" to "obj" to false,
            "{type: Pair, relation: reference}" to "str" to false,
            // A union of entities is sent as their identity, which they share; a union of values is an object.
            "{type: Either, relation: reference}" to "uuid" to true,
            "{type: Either, relation: reference}" to "int" to false,
            "Either" to "int" to false,
            "Shapes" to "obj" to false,
            "Either" to "obj" to false,
            "Shapes" to "str" to false,
            // An owned entity is an object.
            "Part" to "obj" to false,
            "Part" to "uuid" to false,
            // A projection is an object.
            "Summary" to "obj" to false,
            "Summary" to "int" to false,
            // Null needs no mapping of its own, whatever the other side holds.
            "Box" to "nullOnly" to true,
            "list<Box>" to "nullOnly" to true,
            "list<Box>" to "nulls" to true,
            "map<string, Box>" to "nullOnly" to true,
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
            // As the entity, a reference maps through a mapping of its own with the other type.
            "{type: Part, relation: reference}" to "box" to false,
            "{type: Part, relation: reference}" to "text" to false,
        )

    @TestFactory
    fun `two schemas correspond by their types, the formats of a string, and the items and values they hold`(): List<DynamicTest> =
        listOf(
            "str" to "email" to true,
            "email" to "str" to true,
            "email" to "uuid" to false,
            "int" to "num" to true,
            "num" to "int" to true,
            "int" to "str" to false,
            "bool" to "bool" to true,
            "obj" to "counts" to true,
            // Two maps: their values correspond; without additionalProperties, or with `true`, any values.
            "counts" to "counts" to true,
            "counts" to "texts" to false,
            "counts" to "dict" to true,
            "open" to "texts" to true,
            "intMap" to "counts" to true,
            "texts" to "nestedMap" to false,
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
                        "mappings:\n  - ${entry(
                            source = W,
                            target = W,
                            properties = "{$target: {source: $source}}",
                        )}" to
                        expected(valid, "/mappings/0/properties/$target")
                },
            )
        }

    @TestFactory
    fun `a schema that admits only null corresponds to any schema, one that admits no value to none`(): List<DynamicTest> =
        contract.cases(
            mapOf(
                toT("{tNull: {source: str}}") to emptyList(),
                toT("{tText: {source: nullOnly}}") to emptyList(),
                toT("{tRef: {source: nullOnly}}") to emptyList(),
                toT("{tNever: {source: str}}") to listOf("$P052/tNever"),
                toT("{tText: {source: never}}") to listOf("$P052/tText"),
                toT("{tNever: {source: nullOnly}}") to listOf("$P052/tNever"),
                // Also opposite a schema without a type, which any other schema corresponds to.
                toT("{tNever: {source: any}}") to listOf("$P052/tNever"),
                toT("{tAny: {source: never}}") to listOf("$P052/tAny"),
                toT("{tAnys: {source: nevers}}") to listOf("$P052/tAnys"),
                toT("{tAny: {source: nullOnly}}") to emptyList(),
                toT("{tAnys: {source: strings}}") to emptyList(),
            ),
        )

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
                shape(owner = "uuid", items = "partRefs") to emptyList(),
                shape(owner = "uuid", items = "parts") to listOf("RIALTO-P052 /mappings/0/properties/items"),
                shape(owner = "obj", items = "strings") to
                    listOf("RIALTO-P052 /mappings/0/properties/owner", "RIALTO-P052 /mappings/0/properties/items"),
            ),
        )

    @TestFactory
    fun `an enum corresponds to an enum, a string and json only`(): List<DynamicTest> =
        fromWire(
            "Level" to "int" to false,
            "Level" to "bool" to false,
            "Level" to "obj" to false,
            "Level" to "any" to true,
            "json" to "enum" to true,
            "list<Level>" to "numbers" to false,
            // A schema with `enum` and another type has the form of that type.
            "int32" to "intEnum" to true,
            "string" to "intEnum" to false,
            "uuid" to "enum" to false,
            "Ref" to "enum" to false,
            "list<string>" to "enum" to false,
        ) +
            fromContract(
                "int32" to "level" to false,
                "boolean" to "level" to false,
                "json" to "level" to true,
                "Level" to "anything" to true,
                "Level" to "i32" to false,
                "list<Level>" to "nums" to false,
                "list<int32>" to "levels" to false,
            )

    @TestFactory
    fun `schemas that contain themselves are compared once, and still differ where they differ`(): List<DynamicTest> =
        contract.cases(
            mapOf(
                toT("{tTree: {source: tree}}") to emptyList(),
                toT("{tTree: {source: forest}}") to emptyList(),
                toT("{tTree: {source: wideTree}}") to emptyList(),
                toT("{tTree: {source: textTree}}") to listOf("$P052/tTree"),
                toT("{tDeep: {source: tree}}") to listOf("$P052/tDeep"),
            ),
        )

    @TestFactory
    fun `a list of an enum corresponds to a list of an enum or a string, with its members declared (M3_5)`():
        List<DynamicTest> {
        fun members(source: String) = "{v: {source: $source, members: {a: a, b: b}, fallback: a}}"

        return contract.cases(
            mapOf(
                one(type = "list<Level>", properties = members("strings")) to emptyList(),
                one(type = "list<Level>", properties = members("texts"), source = "Many") to emptyList(),
                one(type = "list<string>", properties = members("levels"), source = "Many") to emptyList(),
                one(type = "list<Level>", properties = members("levels"), source = "Many") to emptyList(),
            ),
        )
    }

    @TestFactory
    fun `a string schema with enum is an enum in a collection too, whatever its format`(): List<DynamicTest> =
        contract.cases(
            mapOf(
                toT("{tLinks: {source: mails, members: {a@example.org: 'https://example.org'}}}") to emptyList(),
                toT("{tLinkMap: {source: mailMap, members: {a@example.org: 'https://example.org'}}}") to emptyList(),
                toT("{tLinks: {source: plainMails, fallback: 'https://example.org'}}") to emptyList(),
            ),
        ) + fromWire("list<uuid>" to "mails" to false, "map<string, uuid>" to "mailMap" to false)

    @TestFactory
    fun `a reference has the form its identity ends in, also through a reference that is an identity`(): List<DynamicTest> =
        fromWire(
            "{type: Link, relation: reference}" to "uuid" to true,
            "{type: Link, relation: reference}" to "int" to false,
            "{type: 'map<string, Link>', relation: reference}" to "texts" to true,
        ) +
            fromContract(
                "{type: Link, relation: reference}" to "uid" to true,
                "{type: Link, relation: reference}" to "link" to true,
            )

    @TestFactory
    fun `a reference whose identity does not resolve has no known form`(): List<DynamicTest> =
        contract.cases(
            listOf(
                "{type: Warehouse, relation: reference}",
                "{type: 'list<Warehouse>', relation: reference}",
                "{type: 'set<Warehouse>', relation: reference}",
                "{type: 'map<string, Warehouse>', relation: reference}",
            ).associate {
                """
                types:
                  Warehouse: {kind: entity, identity: [code], properties: {name: {type: string}}}
                  Shipment: {kind: entity, identity: [id], properties: {id: {type: uuid}, warehouse: $it}}
                  Copy: {kind: entity, identity: [id], properties: {id: {type: uuid}, warehouse: $it}}
                shapes:
                  CreateCopy:
                    source: Copy
                    command: create
                    properties: {id: {role: caller}, warehouse: {role: caller, as: identity}}
                mappings:
                  - source: Copy
                    target: Shipment
                    direction: toTarget
                    properties: {id: {source: id}, warehouse: {source: warehouse}}
                  - source: Shipment
                    target: CreateCopy
                    direction: toTarget
                    properties: {id: {source: id}, warehouse: {source: warehouse}}
                """ to listOf("RIALTO-P001 /types/Warehouse/identity/0")
            },
        )

    @Test
    fun `the message names both sides and their forms`() {
        // when
        val messages =
            contract.messages(one("map<string, int32>", "{v: {source: int32}}")) +
                contract.messages(one("list<Box>", "{v: {source: email}}")) +
                contract.messages(one("string", "{v: {source: never}}")) +
                contract.messages(one("Level", "{v: {source: int}}")) +
                contract.messages(toT("{tNever: {source: any}}"))

        // then
        assertThat(messages).containsExactly(
            "'v' of One is a map of int32, which does not correspond to an integer schema with format int32, " +
                "'int32' of $W",
            "'v' of One is a list of an object, which does not correspond to a string schema with format email, " +
                "'email' of $W",
            "'v' of One is string, which does not correspond to a schema that admits no value other than null, " +
                "'never' of $W",
            "'v' of One is an enum, which does not correspond to an integer schema, 'int' of $W",
            "'tNever' of $T is a schema that admits no value other than null, which does not correspond to a schema " +
                "without a declared type, 'any' of $W",
        )
    }

    @Test
    fun `the message names a reference by its entity and both its forms`() {
        // when
        val messages = contract.messages(one(PART_REF, "{v: {source: int}}"))

        // then
        assertThat(messages).containsExactly(
            "'v' of One is a reference to Part, sent as uuid or as an object, which does not correspond to an " +
                "integer schema, 'int' of $W",
        )
    }

    @Test
    fun `a value without a mapping of its own is reported once, with what its schema lacks`() {
        // when
        val messages =
            listOf(
                one("Box", "{v: {source: obj}}"),
                one("list<Box>", "{v: {source: list}}"),
                one("list<Box>", "{v: {source: parts}}"),
                one("map<string, Box>", "{v: {source: dict}}"),
                one("map<string, Box>", "{v: {source: nestedMap}}"),
                toT("{tInline: {source: ref}}"),
                toT("{tInline: {source: obj}}"),
            ).flatMap(contract::messages)

        // then
        assertThat(messages).containsExactly(
            "'obj' of $W maps with Box only through a mapping of its own, but its schema is no \$ref to a schema",
            "'list' of $W maps with Box only through a mapping of its own, but it declares no items",
            "'parts' of $W maps with Box only through a mapping of its own, but its items are no \$ref to a schema",
            "'dict' of $W maps with Box only through a mapping of its own, but it declares no additionalProperties",
            "'nestedMap' of $W maps with Box only through a mapping of its own, but its additionalProperties are no " +
                "\$ref to a schema",
            "'tInline' of $T maps with the schema of 'ref' of $W only through a mapping of its own, but its schema " +
                "is no \$ref to a schema",
            "'obj' of $W and 'tInline' of $T map with each other only through a mapping of their own, but neither " +
                "has a schema that is a \$ref to a schema",
        )
    }

    @TestFactory
    fun `a value object, entity, projection or union maps through a mapping of its own (M3_13, M4_1)`(): List<DynamicTest> =
        contract.cases(
            mapOf(
                one("Box", "{v: {source: ref}}", own = listOf(OBJ_TO_BOX)) to emptyList(),
                one("Box", "{v: {source: ref}}") to listOf(V),
                // In each direction: toward the schema, an entry from the type, or one the other way round.
                one("Box", "{v: {source: ref}}", "both", own = listOf(OBJ_TO_BOX)) to listOf(V),
                one(
                    "Box",
                    "{v: {source: ref}}",
                    "both",
                    own = listOf("{source: $OBJ, target: Box, direction: both, $NAME_ONLY}"),
                ) to
                    emptyList(),
                one(
                    "Box",
                    "{v: {source: ref}}",
                    "both",
                    own = listOf(OBJ_TO_BOX, "{source: Box, target: $OBJ, direction: toTarget, $NAME_ONLY}"),
                ) to
                    emptyList(),
                one(
                    "Box",
                    "{v: {source: ref}}",
                    "both",
                    own = listOf(OBJ_TO_BOX, "{source: Box, target: $OBJ, direction: toSource, $NAME_ONLY}"),
                ) to listOf(V),
                // A converter converts in its direction, which then needs no mapping of its own.
                one("Box", "{v: {source: ref, converter: {toSource: show}}}", "both", own = listOf(OBJ_TO_BOX)) to
                    emptyList(),
                // A nullable reference, and a reference as the only schema of an allOf.
                one("Box", "{v: {source: nullRef}}", own = listOf(OBJ_TO_BOX)) to emptyList(),
                one("Box", "{v: {source: allOfRef}}", own = listOf(OBJ_TO_BOX)) to emptyList(),
                // A declaration that only annotates the property leads nowhere; one that declares a type does.
                one("Box", "{v: {source: ref}}", source = WIDE, own = listOf(OBJ_TO_BOX)) to emptyList(),
                one("Box", "{v: {source: obj}}", source = WIDE, own = listOf(OBJ_TO_BOX)) to listOf(V),
                one("Box", "{v: {source: described}}", own = listOf(OBJ_TO_BOX)) to listOf(V),
                one("Box", "{v: {source: always}}", own = listOf(OBJ_TO_BOX)) to listOf(V),
                // The elements of a list or set and the values of a map; an array without items has no schema.
                one("list<Box>", "{v: {source: refs}}", own = listOf(OBJ_TO_BOX)) to emptyList(),
                one("set<Box>", "{v: {source: refs}}") to listOf(V),
                one("list<Box>", "{v: {source: list}}", own = listOf(OBJ_TO_BOX)) to listOf(V),
                one("map<string, Box>", "{v: {source: refMap}}", own = listOf(OBJ_TO_BOX)) to emptyList(),
                // An owned entity, a projection and a union of values.
                one("Part", "{v: {source: ref}}", own = listOf(OBJ_TO_PART)) to
                    emptyList(),
                one(
                    "Summary",
                    "{v: {source: ref}}",
                    own = listOf("{source: $OBJ, target: Summary, direction: toTarget, $ID_ONLY}"),
                ) to
                    emptyList(),
                one(
                    "Shapes",
                    "{v: {source: shape}}",
                    own =
                        listOf(
                            "{source: api#/components/schemas/Shape, target: Shapes, direction: toTarget, variants: {box: box, lid: lid}}",
                            OBJ_TO_BOX,
                            "{source: $OBJ, target: Lid, direction: toTarget, properties: {size: {source: size}}, " +
                                "ignore: [name, id]}",
                        ),
                ) to emptyList(),
                one("Shapes", "{v: {source: shape}}", own = listOf(OBJ_TO_BOX)) to listOf(V),
            ),
        )

    @TestFactory
    fun `a reference maps as its entity or identity through a mapping of its own (M3_13, M4_1)`(): List<DynamicTest> =
        contract.cases(
            mapOf(
                // A reference sent as its entity, also as the elements of a list.
                one(PART_REF, "{v: {source: ref}}", own = listOf(OBJ_TO_PART)) to emptyList(),
                one(PART_REF, "{v: {source: ref}}") to listOf(V),
                one("{type: 'list<Part>', relation: reference}", "{v: {source: refs}}", own = listOf(OBJ_TO_PART)) to
                    emptyList(),
                one("{type: Either, relation: reference}", "{v: {source: ref}}") to listOf(V),
                // A composite identity is an object: the entity maps through a mapping of its own (M4.1).
                one("{type: Pair, relation: reference}", "{v: {source: pairKey}}", own = listOf(KEY_TO_PAIR)) to
                    emptyList(),
                one("{type: Pair, relation: reference}", "{v: {source: pairKey}}") to listOf(V),
                // An identity that is a value object maps through a mapping of its own, and so may the entity. An inline
                // schema can have neither.
                one(KEYED_REF, "{v: {source: pairKey}}", own = listOf(KEY_TO_KEY)) to emptyList(),
                one(KEYED_REF, "{v: {source: pairKey}}", own = listOf(KEY_TO_KEYED)) to emptyList(),
                one(KEYED_REF, "{v: {source: pairKey}}") to listOf(V),
                one(KEYED_REF, "{v: {source: obj}}", own = listOf(KEY_TO_KEY)) to listOf(V),
                one(KEYED_REF, "{v: {source: uuid}}") to listOf(V),
                one("{type: 'list<Keyed>', relation: reference}", "{v: {source: keys}}", own = listOf(KEY_TO_KEY)) to
                    emptyList(),
                one("{type: 'list<Keyed>', relation: reference}", "{v: {source: keys}}") to listOf(V),
                one("{type: 'map<string, Keyed>', relation: reference}", "{v: {source: keyMap}}") to listOf(V),
                // Also when the identity is a reference to an entity with such an identity.
                one("{type: KeyLink, relation: reference}", "{v: {source: pairKey}}", own = listOf(KEY_TO_KEY)) to
                    emptyList(),
                one("{type: KeyLink, relation: reference}", "{v: {source: pairKey}}") to listOf(V),
                // The same identity on both sides passes as it is.
                one(KEYED_REF, "{v: {source: keyed}}", source = "Many") to emptyList(),
                // Path keys build the value they lead into, so a property of the source with its name is no pair.
                one("Box", "{v.name: {source: str}}") to emptyList(),
            ),
        )

    @TestFactory
    fun `between two contract types, or two schemas, a nested value maps through a mapping of its own too (M4_1)`():
        List<DynamicTest> =
        contract.cases(
            mapOf(
                // Two contract types: another type maps through its own mapping, the same type passes as it is.
                one("Box", "{v: {source: crate}}", source = "Many") to listOf(V),
                one("Box", "{v: {source: crate}}", source = "Many", own = listOf(CRATE_TO_BOX)) to emptyList(),
                one("list<Box>", "{v: {source: crates}}", source = "Many", own = listOf(CRATE_TO_BOX)) to emptyList(),
                one("Box", "{v: {source: box}}", source = "Many") to emptyList(),
                // Two schemas: one with properties maps through its own mapping, the same schema passes as it is.
                toT("{tRef: {source: ref}}") to listOf("$P052/tRef"),
                toT("{tRef: {source: ref}}", OBJ_TO_OBJ2) to emptyList(),
                toT("{tSame: {source: ref}}") to emptyList(),
                toT("{tInline: {source: ref}}") to listOf("$P052/tInline"),
                toT("{tRef: {source: obj}}") to listOf("$P052/tRef"),
                toT("{tRefs: {source: refs}}", OBJ_TO_OBJ2) to emptyList(),
                toT("{tRefMap: {source: refMap}}", OBJ_TO_OBJ2) to
                    emptyList(),
                toT("{tAny: {source: str}}") to emptyList(),
            ),
        )

    /** Returns a contract that maps the schema `W` to the schema `T` by [properties], followed by the entries [own]. */
    private fun toT(
        properties: String,
        vararg own: String,
    ) = "$TYPES\nmappings:\n  - ${entry(source = W, target = T, properties = properties)}" +
        own.joinToString("") { "\n  - $it" }

    /**
     * Returns an entry that maps [properties], and ignores every other property of its sides.
     *
     * @param properties the entries under `properties`, in braces, each with a `source`
     */
    private fun entry(
        source: String,
        target: String,
        properties: String,
        direction: String = "toTarget",
    ): String {
        val mapped = ContractMapper.yaml.readTree(properties)
        val sources = mapped.values().map { it.path("source").asString() }
        val left =
            namesOf(source) - sources.map(::first).toSet() +
                (namesOf(target) - mapped.propertyNames().map(::first).toSet())
        return "{source: $source, target: $target, direction: $direction, properties: $properties, " +
            "ignore: [${left.joinToString()}]}"
    }

    private fun first(path: String) = path.substringBefore('.')

    /** Returns the names of the properties of the type or schema [side]. */
    private fun namesOf(side: String): Set<String> {
        if ('#' !in side) {
            val types = ContractMapper.yaml.readTree(TYPES).path("types")
            return if (side == ONE) {
                setOf("id", "v")
            } else {
                types
                    .path(side)
                    .path("properties")
                    .propertyNames()
                    .toSet()
            }
        }

        val schema = ContractMapper.json.readTree(API).at(side.substringAfter('#'))
        val inherited = schema.path("allOf").values().mapNotNull { it.get($$"$ref")?.asString() }
        return (schema.path("properties").propertyNames() + inherited.flatMap(::namesOf)).toSet()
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

    /**
     * Returns a contract that maps [properties] of [source] to the entity `One`, next to its `id`.
     *
     * @param type the type of the property `v` of `One`, or its whole declaration in braces
     * @param own the entries to add, which map the values that `v` holds
     */
    private fun one(
        type: String,
        properties: String,
        direction: String = "toTarget",
        source: String = W,
        own: List<String> = emptyList(),
    ): String {
        val property =
            if (type.startsWith("{")) {
                type.dropLast(1) + ", nullable: true}"
            } else {
                "{type: '$type', nullable: true}"
            }

        return "$TYPES  One: {kind: entity, identity: [id], properties: {id: {type: uuid}, v: $property}}\n" +
            "mappings:\n  - ${entry(source, ONE, "{id: {source: id}, " + properties.drop(1), direction)}" +
            own.joinToString("") { "\n  - $it" }
    }

    /**
     * Returns a contract that maps the schema `W` to a create command.
     *
     * The command sends its owner as an identity and its items as commands.
     *
     * @param owner the property of `W` that the owner is read from
     * @param items the property of `W` that the items are read from
     */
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
          - ${entry(W, "CreateHolder", "{id: {source: uuid}, owner: {source: $owner}, items: {source: $items}}")}
          - ${entry(W, "CreatePart", "{id: {source: uuid}}")}
        """.trimIndent()

    private companion object {
        const val ONE = "One"
        const val W = "api#/components/schemas/W"
        const val T = "api#/components/schemas/T"
        const val WIDE = "api#/components/schemas/Wide"
        const val OBJ = "api#/components/schemas/Obj"
        const val NAME_ONLY = "properties: {name: {source: name}}, ignore: [id, size]"
        const val OBJ_TO_BOX = "{source: $OBJ, target: Box, direction: toTarget, $NAME_ONLY}"
        const val ID_ONLY = "properties: {id: {source: id}}, ignore: [name, size]"
        const val OBJ_TO_PART = "{source: $OBJ, target: Part, direction: toTarget, $ID_ONLY}"
        const val PART_REF = "{type: Part, relation: reference}"
        const val KEYED_REF = "{type: Keyed, relation: reference}"
        const val V = "RIALTO-P052 /mappings/0/properties/v"
        const val P052 = "RIALTO-P052 /mappings/0/properties"
        const val OBJ2 = "api#/components/schemas/Obj2"
        const val OBJ_TO_OBJ2 = "{source: $OBJ, target: $OBJ2, direction: toTarget, $NAME_ONLY}"
        const val CRATE_TO_BOX = "{source: Crate, target: Box, direction: toTarget, properties: {name: {source: name}}}"
        const val KEY_PROPERTIES = "properties: {a: {source: a}, b: {source: b}}"
        const val KEY_TO_PAIR =
            "{source: api#/components/schemas/PairKey, target: Pair, direction: toTarget, $KEY_PROPERTIES}"
        const val KEY_TO_KEY =
            "{source: api#/components/schemas/PairKey, target: Key, direction: toTarget, $KEY_PROPERTIES}"
        const val KEY_TO_KEYED =
            "{source: api#/components/schemas/PairKey, target: Keyed, direction: toTarget, " +
                "properties: {key: {custom: true}}, ignore: [a, b]}"

        const val TYPES = """
sources:
  api: {kind: openapi, path: api.json, version: 1.0.0, status: current}
types:
  Ref: {kind: value, wraps: uuid}
  Level: {kind: enum, members: [a, b]}
  Link: {kind: entity, identity: [part], properties: {part: {type: Part, relation: reference}}}
  Box: {kind: value, properties: {name: {type: string}}}
  Part: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
  Unit: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
  Either: {kind: union, discriminator: kind, variants: {part: Part, unit: Unit}}
  Summary: {kind: projection, source: Part, properties: [id]}
  Lid: {kind: value, properties: {size: {type: int32}}}
  Shapes: {kind: union, discriminator: kind, variants: {box: Box, lid: Lid}}
  Pair: {kind: entity, identity: [a, b], properties: {a: {type: uuid}, b: {type: string}}}
  Key: {kind: value, properties: {a: {type: uuid}, b: {type: string}}}
  Keyed: {kind: entity, identity: [key], properties: {key: {type: Key}}}
  KeyLink: {kind: entity, identity: [keyed], properties: {keyed: {type: Keyed, relation: reference}}}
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
      crate: {type: Crate}
      crates: {type: 'list<Crate>'}
      level: {type: Level}
      anything: {type: json}
      levels: {type: 'list<Level>'}
      link: {type: Link, relation: reference}
      keyed: {type: Keyed, relation: reference}
  Crate: {kind: value, properties: {name: {type: string}}}
"""

        const val API = $$"""
{
  "openapi": "3.1.0",
  "info": {"title": "api", "version": "1.0.0"},
  "paths": {},
  "components": {
    "schemas": {
      "W": {
        "type": "object",
        "properties": {
          "mails": {"type": "array", "items": {"type": "string", "format": "email", "enum": ["a@example.org"]}},
          "mailMap": {
            "type": "object",
            "additionalProperties": {"type": "string", "format": "email", "enum": ["a@example.org"]}
          },
          "plainMails": {"type": "array", "items": {"type": "string", "format": "email"}},
          "nevers": {"type": "array", "items": {"allOf": [{"type": "string"}, {"type": "integer"}]}},
          "id": {"type": "string", "format": "uuid"},
          "str": {"type": "string"},
          "uuid": {"type": "string", "format": "uuid"},
          "email": {"type": "string", "format": "email"},
          "dateTime": {"type": "string", "format": "date-time"},
          "date": {"type": "string", "format": "date"},
          "time": {"type": "string", "format": "time"},
          "timeLocal": {"type": "string", "format": "time-local"},
          "dateTimeLocal": {"type": "string", "format": "date-time-local"},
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
          "intEnum": {"type": "integer", "enum": [1, 2]},
          "strings": {"type": "array", "items": {"type": "string"}},
          "numbers": {"type": "array", "items": {"type": "number"}},
          "list": {"type": "array"},
          "nested": {"type": "array", "items": {"type": "array", "items": {"type": "string"}}},
          "parts": {"type": "array", "items": {"type": "object", "properties": {"id": {"type": "string"}}}},
          "v": {"$ref": "#/components/schemas/Obj"},
          "partRefs": {"type": "array", "items": {"$ref": "#/components/schemas/W"}},
          "ref": {"$ref": "#/components/schemas/Obj"},
          "nullRef": {"anyOf": [{"$ref": "#/components/schemas/Obj"}, {"type": "null"}]},
          "allOfRef": {"allOf": [{"$ref": "#/components/schemas/Obj"}]},
          "refs": {"type": "array", "items": {"$ref": "#/components/schemas/Obj"}},
          "refMap": {"type": "object", "additionalProperties": {"$ref": "#/components/schemas/Obj"}},
          "shape": {"$ref": "#/components/schemas/Shape"},
          "counts": {"type": "object", "additionalProperties": {"type": "integer"}},
          "dict": {"type": "object"},
          "texts": {"type": "object", "additionalProperties": {"type": "string"}},
          "intMap": {"type": "object", "additionalProperties": {"type": "integer", "format": "int64"}},
          "nestedMap": {"type": "object", "additionalProperties": {"type": "object", "additionalProperties": {"type": "string"}}},
          "open": {"type": "object", "additionalProperties": true},
          "nullOnly": {"type": "null"},
          "nulls": {"type": "array", "items": {"type": "null"}},
          "never": {"allOf": [{"type": "string"}, {"type": "integer"}]},
          "described": {"description": "Only a description", "x-order": 1},
          "whole": {"allOf": [{"type": "integer"}, {"type": "number"}]},
          "pairKey": {"$ref": "#/components/schemas/PairKey"},
          "keys": {"type": "array", "items": {"$ref": "#/components/schemas/PairKey"}},
          "keyMap": {"type": "object", "additionalProperties": {"$ref": "#/components/schemas/PairKey"}},
          "tree": {"$ref": "#/components/schemas/Tree"},
          "forest": {"type": "array", "items": {"type": "array", "items": {"$ref": "#/components/schemas/Tree"}}},
          "textTree": {"$ref": "#/components/schemas/TextTree"},
          "wideTree": {
            "allOf": [
              {"type": "array", "items": {"$ref": "#/components/schemas/Tree"}},
              {"items": {"$ref": "#/components/schemas/Tree"}}
            ]
          },
          "always": true
        }
      },
      "Wide": {
        "allOf": [
          {"$ref": "#/components/schemas/W"},
          {
            "properties": {
              "ref": {"description": "The box", "x-order": 2},
              "obj": {"type": "object"}
            }
          }
        ]
      },
      "Tree": {"type": ["array", "integer"], "items": {"$ref": "#/components/schemas/Tree"}},
      "TextTree": {"type": "array", "items": {"type": ["string"]}},
      "Obj2": {"type": "object", "properties": {"name": {"type": "string"}}},
      "PairKey": {
        "type": "object",
        "required": ["a", "b"],
        "properties": {"a": {"type": "string", "format": "uuid"}, "b": {"type": "string"}}
      },
      "T": {
        "type": "object",
        "properties": {
          "tRef": {"$ref": "#/components/schemas/Obj2"},
          "tSame": {"$ref": "#/components/schemas/Obj"},
          "tInline": {"type": "object", "properties": {"name": {"type": "string"}}},
          "tRefs": {"type": "array", "items": {"$ref": "#/components/schemas/Obj2"}},
          "tRefMap": {"type": "object", "additionalProperties": {"$ref": "#/components/schemas/Obj2"}},
          "tAny": {},
          "tAnys": {"type": "array", "items": {}},
          "tLinks": {
            "type": "array",
            "items": {"type": "string", "format": "uri", "enum": ["https://example.org"]}
          },
          "tLinkMap": {
            "type": "object",
            "additionalProperties": {"type": "string", "format": "uri", "enum": ["https://example.org"]}
          },
          "tText": {"type": "string"},
          "tTree": {"$ref": "#/components/schemas/Tree"},
          "tDeep": {"type": "array", "items": {"type": "array", "items": {"type": "string"}}},
          "tNull": {"type": "null"},
          "tNever": {"allOf": [{"type": "string"}, {"type": "integer"}]}
        }
      },
      "Obj": {
        "type": "object",
        "properties": {
          "name": {"type": "string"},
          "id": {"type": "string", "format": "uuid"},
          "size": {"type": "integer", "format": "int32"}
        }
      },
      "Shape": {
        "oneOf": [{"$ref": "#/components/schemas/Obj"}],
        "discriminator": {
          "propertyName": "kind",
          "mapping": {"box": "#/components/schemas/Obj", "lid": "#/components/schemas/Obj"}
        }
      }
    }
  }
}
"""
    }
}
