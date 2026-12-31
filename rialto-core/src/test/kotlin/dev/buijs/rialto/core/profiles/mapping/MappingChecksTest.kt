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

import dev.buijs.rialto.core.validation.InlineContract
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * Tests the checks of the mapping profile on small contracts, in addition to the shared test contracts.
 *
 * Each case adds its `mappings` to the types, storage and OpenAPI document below.
 */
class MappingChecksTest {
    @TempDir
    lateinit var work: Path

    private val contract by lazy { InlineContract(work = work, files = mapOf("api.json" to API, "schema.sql" to SQL)) }

    @TestFactory
    fun `the sides of a mapping are entities, values, projections, shapes, unions and schemas (M2_8)`(): List<DynamicTest> =
        cases(
            """
            - source: api#/components/schemas/Diamond
              target: Holder
              direction: toTarget
              properties:
                name.first: {source: first}
            - source: api#/components/schemas/Thing
              target: Holder
              direction: toTarget
              properties:
                name.first: {source: id}
              ignore: [id, count, child]
            """ to
                listOf(
                    "RIALTO-P025 /mappings/0",
                    "RIALTO-P025 /mappings/1",
                ),
            """
            - source: api#/components/schemas/Thing
              target: ViewOfView
              direction: toTarget
              properties:
                id: {source: id}
              ignore: [count, child]
            - source: ThingView
              target: api#/components/schemas/Versioned
              direction: toTarget
              properties:
                count: {version: stored}
              ignore: [id, count]
            - source: api#/components/schemas/Base
              target: PatchName
              direction: toTarget
              properties:
                first: {source: first}
            """ to emptyList(),
            """
            - source: api#/components/schemas/Base
              target: Status
              direction: toTarget
              ignore: [first]
            """ to emptyList(),
            """
            - source: api#/components/schemas/Thing
              target: api#/components/schemas/Versioned
              direction: toTarget
              properties:
                count: {version: stored}
              ignore: [id, child, count]
            - source: api#/components/schemas/Thing
              target: Child
              direction: toTarget
              properties:
                id: {version: stored}
              ignore: [count, child]
            - source: PA
              target: api#/components/schemas/Variant
              direction: toTarget
              properties:
                x: {source: x}
            """ to
                listOf(
                    "RIALTO-P025 /mappings/0/properties/count",
                    "RIALTO-P025 /mappings/1/properties/id",
                    // The name of Child has no coverage, and the key names the id of the external side only (M2.11).
                    "RIALTO-P025 /mappings/1",
                    "RIALTO-P025 /mappings/1",
                    // The nullable PA.x fills the required x of the schema (M3.12).
                    "RIALTO-P051 /mappings/2/properties/x",
                ),
        )

    @TestFactory
    fun `toward the source, two entries never fill the same path, nor one a path inside the other's (C5_2)`():
        List<DynamicTest> =
        cases(
            """
            - source: Holder
              target: api#/components/schemas/Thing
              direction: toSource
              properties:
                id: {source: name, converter: {toSource: parseName}}
                count: {source: id, converter: {toSource: parseId}}
                child: {source: name.first}
            - source: Holder
              target: api#/components/schemas/Thing
              direction: toSource
              properties:
                child: {source: name.first}
                id: {source: name, converter: {toSource: parseName}}
                count: {source: id, converter: {toSource: parseId}}
            - source: Child
              target: api#/components/schemas/Thing
              direction: both
              properties:
                id: {source: id}
                count: {source: name, converter: {toTarget: count, toSource: name}}
                child: {source: name}
            """ to
                listOf(
                    "RIALTO-P025 /mappings/0/properties/child",
                    "RIALTO-P025 /mappings/1/properties/id",
                    "RIALTO-P025 /mappings/2/properties/child",
                ),
            // Toward the target only, one source property may feed several.
            """
            - source: Child
              target: api#/components/schemas/Thing
              direction: toTarget
              properties:
                id: {source: id}
                count: {source: name, converter: {toTarget: count}}
                child: {source: name}
            """ to emptyList(),
        )

    @TestFactory
    fun `toward the target, no entry fills a property and another a path inside it (M2_1, C5_2)`(): List<DynamicTest> {
        // given
        fun mapping(direction: String) =
            """
            - source: Holder
              target: Named
              direction: $direction
              properties:
                name.first: {source: id}
                name: {source: name}
            """

        // expect
        return cases(
            mapping("toTarget") to listOf("RIALTO-P025 /mappings/0/properties/name"),
            // Toward the source the nullable name.first fills id, which is not nullable (M3.12).
            mapping("both") to
                listOf("RIALTO-P025 /mappings/0/properties/name", "RIALTO-P051 /mappings/0/properties/name.first"),
            // Toward the source the target is only read.
            mapping("toSource") to listOf("RIALTO-P051 /mappings/0/properties/name.first"),
        )
    }

    @TestFactory
    fun `a mapping side in an OpenAPI document is one of its schemas, itself an object (K1_13)`(): List<DynamicTest> =
        cases(
            """
            - {source: api#/components/schemas/Thing/properties, target: Thing, direction: toTarget}
            - {source: api#/components/schemas/Anything, target: Thing, direction: toTarget}
            """ to listOf("RIALTO-S007 /mappings/0/source", "RIALTO-S007 /mappings/1/source"),
            // A $ref it reaches that points at nothing does not resolve (K1.2).
            """
            - {source: api#/components/schemas/Broken, target: Thing, direction: toTarget}
            """ to listOf("RIALTO-S002 /mappings/0/source"),
        )

    @TestFactory
    fun `a union with a variant of another kind has the properties of its value variants`(): List<DynamicTest> =
        contract.cases(
            cases =
                mapOf(
                    TYPES.replace(
                        oldValue = "types:\n",
                        newValue = "types:\n$ODD",
                    ) +
                        "mappings:\n" +
                        "- {source: api#/components/schemas/Pay, target: Odd, direction: toTarget, " +
                        "variants: {a: n, b: s}}" +
                        "\n- {source: api#/components/schemas/Base, target: Name, direction: toTarget, " +
                        "properties: {first: {source: first}}}" +
                        "\n- {source: api#/components/schemas/Base, target: Status, direction: toTarget, ignore: [first]}"
                        to listOf("RIALTO-P002 /types/Odd/variants"),
                ),
        )

    @TestFactory
    fun `a presence flag is a non-nullable boolean of the target (M3_11)`(): List<DynamicTest> =
        cases(
            """
            - source: PatchName
              target: api#/components/schemas/Flags
              direction: toTarget
              properties:
                flag: {presence: first}
                oflag: {presence: first}
                nflag: {presence: first}
                aflag: {presence: first}
                lflag: {presence: first}
              ignore: [first]
            - source: PatchName
              target: FlagView
              direction: toTarget
              properties:
                set: {presence: first}
              ignore: [first]
            """ to
                listOf(
                    "RIALTO-P039 /mappings/0/properties/oflag",
                    "RIALTO-P039 /mappings/0/properties/nflag",
                    "RIALTO-P039 /mappings/0/properties/aflag",
                    "RIALTO-P039 /mappings/0/properties/lflag",
                    "RIALTO-P039 /mappings/1/properties/set",
                ),
            // A property of one variant is no flag of the union: a finding, not a failure.
            """
            - source: PatchName
              target: Pay
              direction: toTarget
              properties:
                x: {presence: first}
              variants: {a: a}
            """ to listOf("RIALTO-P039 /mappings/0/properties/x"),
        )

    @TestFactory
    fun `enum members correspond only as declared (M3_5)`(): List<DynamicTest> = cases(*ENUM_MEMBERS)

    @TestFactory
    fun `a contract string is open, and enums are judged where a key or source path ends (M3_5, M2_10)`():
        List<DynamicTest> =
        cases(
            """
            - source: Texts
              target: Levels
              direction: toTarget
              properties:
                state: {source: state}
              ignore: [open]
            - source: api#/components/schemas/Levels
              target: Nest
              direction: toTarget
              properties:
                inner.state: {source: state}
              ignore: [open, nstate, three, one, num, inner.open]
            - source: api#/components/schemas/Nested
              target: Levels
              direction: toTarget
              properties:
                state: {source: inner.state, members: {a: a, b: b, c: c}}
                open: {source: inner.nope}
              ignore: [inner.open, inner.nstate, inner.three, inner.one, inner.num]
            - source: api#/components/schemas/Levels
              target: Levels
              direction: toTarget
              properties:
                nope.x: {source: state}
              ignore: [open, state, nstate, three, one, num]
            """ to
                listOf(
                    "RIALTO-P050 /mappings/0/properties/state",
                    "RIALTO-P050 /mappings/1/properties/inner.state",
                    "RIALTO-P025 /mappings/3/properties/nope.x",
                ),
        )

    @TestFactory
    fun `the members of an entry relate the content of a collection (M3_5)`(): List<DynamicTest> =
        cases(
            """
            - source: TextLists
              target: Lists
              direction: toTarget
              properties:
                items: {source: items}
                unique: {source: unique}
                keyed: {source: keyed}
            - source: TextLists
              target: api#/components/schemas/Lists
              direction: toTarget
              properties:
                items: {source: items}
                unique: {source: unique}
                keyed: {source: keyed}
            - source: api#/components/schemas/Lists
              target: api#/components/schemas/Lists
              direction: toTarget
              properties:
                items: {source: items}
                unique: {source: unique}
                keyed: {source: keyed}
            """ to
                listOf(
                    "RIALTO-P050 /mappings/0/properties/items",
                    "RIALTO-P050 /mappings/0/properties/unique",
                    "RIALTO-P050 /mappings/0/properties/keyed",
                    "RIALTO-P050 /mappings/1/properties/items",
                    "RIALTO-P050 /mappings/1/properties/keyed",
                    "RIALTO-P050 /mappings/2/properties/items",
                    "RIALTO-P050 /mappings/2/properties/keyed",
                ),
            """
            - source: TextLists
              target: Lists
              direction: toTarget
              properties:
                items: {source: items, members: {a: a}, fallback: b}
                unique: {source: unique, members: {a: a, z: z}, fallback: b}
                keyed: {source: keyed, converter: {toTarget: parseLevels}}
            """ to listOf("RIALTO-P050 /mappings/0/properties/unique/members/z"),
        )

    @TestFactory
    fun `members, fallback and unknown do nothing without an enum, so they are an error there (M3_5)`(): List<DynamicTest> =
        cases(
            """
            - source: api#/components/schemas/Nulls
              target: NullsSource
              direction: toTarget
              properties:
                id: {source: id, members: {a: b}}
                text: {source: text, fallback: a}
                x: {source: loose, unknown: keep}
              ignore: [outer, inside]
            - source: api#/components/schemas/Nulls
              target: Thing
              direction: toTarget
              properties:
                id: {source: inside.nope, members: {a: b}}
                parent.nope: {source: text, members: {a: b}}
              ignore: [outer, id, loose, inside.deep, state, count, note, code, parent.first, child]
            """ to
                listOf(
                    "RIALTO-P050 /mappings/0/properties/id/members",
                    "RIALTO-P050 /mappings/0/properties/text/fallback",
                    "RIALTO-P050 /mappings/0/properties/x/unknown",
                    // A path that leads nowhere has no known values, and one of the contract is reported by its name.
                    "RIALTO-P025 /mappings/1/properties/parent.nope",
                ),
            // A property that does not exist is reported once, and an enum onto another type is so by its type.
            """
            - source: api#/components/schemas/Levels
              target: Levels
              direction: toTarget
              properties:
                state: {source: num, members: {a: a}}
                open: {source: nope, members: {a: a}}
              ignore: [state, open, nstate, three, one]
            """ to
                listOf(
                    "RIALTO-P025 /mappings/0/properties/open/source",
                    "RIALTO-P052 /mappings/0/properties/state",
                ),
        )

    @TestFactory
    fun `a value object that wraps a string is an open string for an enum (M3_5, M3_13)`(): List<DynamicTest> =
        cases(
            """
            - source: Coded
              target: Levels
              direction: toTarget
              properties:
                state: {source: state}
              ignore: [open]
            """ to listOf("RIALTO-P050 /mappings/0/properties/state"),
            """
            - source: Coded
              target: Levels
              direction: toTarget
              properties:
                state: {source: state, members: {a: a}, fallback: b}
              ignore: [open]
            """ to emptyList(),
        )

    @TestFactory
    fun `a stored version is no enum mapping (M3_5)`(): List<DynamicTest> =
        cases(
            """
            - source: Thing
              target: api#/components/schemas/Levels
              direction: toTarget
              properties:
                state: {version: stored}
              ignore: [id, state, count, note, code, parent, child, open, nstate, three, one, num]
            """ to emptyList(),
        )

    @TestFactory
    fun `a path through a list whose elements can be null can end in null (M3_12)`(): List<DynamicTest> =
        cases(
            """
            - source: Stops
              target: NullsTarget
              direction: toTarget
              properties: {id: {source: plain.name}, text: {source: holes.name}}
            """ to listOf("RIALTO-P051 /mappings/0/properties/text"),
        )

    @TestFactory
    fun `union variants correspond only as declared (M3_10)`(): List<DynamicTest> = cases(*UNION_VARIANTS)

    @TestFactory
    fun `the constant of a variant covers its discriminator, which is no enum mapping (K2_8, M3_5)`(): List<DynamicTest> =
        cases(
            """
            - source: PK
              target: api#/components/schemas/Kinded
              direction: both
              ignore: [level]
            - source: api#/components/schemas/Kinded
              target: PK
              direction: both
              ignore: [level]
            - source: PK
              target: api#/components/schemas/Typed
              direction: both
              properties:
                type: {source: kind}
              ignore: [level]
            - source: api#/components/schemas/Typed
              target: PK
              direction: toTarget
              properties:
                kind: {source: type}
              ignore: [level]
            """ to emptyList(),
            // Another property is one, also when it is mapped onto a property called as the discriminator.
            """
            - source: PK
              target: api#/components/schemas/PlainKinded
              direction: toTarget
              properties:
                kind: {source: level}
            - source: PK
              target: api#/components/schemas/Typed
              direction: toTarget
              properties:
                type: {source: level}
            """ to
                listOf(
                    "RIALTO-P050 /mappings/0/properties/kind",
                    "RIALTO-P050 /mappings/1/properties/type",
                ),
        )

    @TestFactory
    fun `keys, source paths and ignore name properties of the sides (M2_8, M2_10)`(): List<DynamicTest> =
        cases(
            """
            - source: api#/components/schemas/Thing
              target: Thing
              direction: toTarget
              properties:
                id: {source: id}
                count: {source: nope.x}
                parent.first: {source: id}
                note.x: {source: id}
                child.nope: {source: id}
                code.x: {source: id}
                parent.nope: {source: id}
              ignore: [nope, state, count, child, child.id, child.name]
            """ to
                listOf(
                    "RIALTO-P025 /mappings/0/properties/count/source",
                    "RIALTO-P025 /mappings/0/properties/note.x",
                    "RIALTO-P025 /mappings/0/properties/child.nope",
                    "RIALTO-P025 /mappings/0/properties/code.x",
                    "RIALTO-P025 /mappings/0/properties/parent.nope",
                    "RIALTO-P025 /mappings/0/ignore/0",
                ),
            """
            - source: Thing
              target: api#/components/schemas/Thing
              direction: toTarget
              properties:
                id: {source: id}
                count: {source: count}
                child: {source: child}
                state.x: {source: id}
              ignore: [state, note, code, parent]
            """ to listOf("RIALTO-P025 /mappings/0/properties/state.x"),
            """
            - source: api#/components/schemas/Thing
              target: Thing
              direction: toTarget
              properties:
                id: {source: id}
                count: {source: count}
                child: {source: {identity: id, command: nope}}
              ignore: [child, state, note, code, parent]
            """ to listOf("RIALTO-P025 /mappings/0/properties/child/source/command"),
        )

    @TestFactory
    fun `a property is mapped or ignored, never both (M2_8)`(): List<DynamicTest> =
        cases(
            // Both sides have state, or only the source has loose: the entry maps the one that is ignored.
            """
            - source: api#/components/schemas/Levels
              target: Levels
              direction: toTarget
              properties:
                state: {source: state, members: {a: a, b: b, c: c}}
              ignore: [open, state, nstate, three, one, num]
            - source: api#/components/schemas/Nulls
              target: NullsTarget
              direction: toTarget
              properties:
                id: {source: id}
                text: {source: loose}
              ignore: [loose, text, outer, inside]
            """ to
                listOf(
                    "RIALTO-P025 /mappings/0/ignore/1",
                    "RIALTO-P025 /mappings/1/ignore/0",
                ),
            // The entry maps the state of the target only, so the state of the source may be left out. The entry is still
            // checked as any other.
            """
            - source: api#/components/schemas/Levels
              target: Levels
              direction: toTarget
              properties:
                state: {source: open, members: {a: a}, fallback: b}
                open: {source: open}
              ignore: [state, nstate, three, one, num]
            - source: api#/components/schemas/Levels
              target: Levels
              direction: toTarget
              properties:
                state: {source: num}
                open: {source: open}
              ignore: [state, nstate, three, one]
            """ to
                listOf(
                    "RIALTO-P050 /mappings/0/properties/open",
                    "RIALTO-P050 /mappings/1/properties/open",
                    "RIALTO-P052 /mappings/1/properties/state",
                ),
            // Authored code, a flag and a stored version give no value of the property itself.
            """
            - source: api#/components/schemas/Levels
              target: Levels
              direction: toTarget
              properties:
                state: {custom: true}
              ignore: [open, state, nstate, three, one, num]
            - source: PatchName
              target: api#/components/schemas/Flags
              direction: toTarget
              properties:
                flag: {presence: first}
              ignore: [flag, first, oflag, nflag, aflag, lflag]
            - source: api#/components/schemas/Thing
              target: Thing
              direction: toTarget
              properties:
                id: {source: id}
                count: {version: stored}
                child: {source: child}
              ignore: [count, state, note, code, parent]
            """ to emptyList(),
        )

    @TestFactory
    fun `a property of which an entry maps a part is not ignored as well (M2_8)`(): List<DynamicTest> =
        cases(
            // The entry fills a part of parent, or reads a part of name.
            """
            - source: api#/components/schemas/Thing
              target: Thing
              direction: toTarget
              properties:
                id: {source: id}
                count: {source: count}
                parent.first: {source: id}
                child: {source: child}
              ignore: [parent, state, note, code]
            - source: Holder
              target: api#/components/schemas/Base
              direction: toTarget
              properties:
                first: {source: name.first}
              ignore: [name, id]
            """ to
                listOf(
                    "RIALTO-P025 /mappings/0/ignore/0",
                    "RIALTO-P025 /mappings/1/ignore/0",
                ),
        )

    @TestFactory
    fun `on a side of the contract, a source or ignore path resolves all the way (M2_8)`(): List<DynamicTest> =
        cases(
            """
            - source: Holder
              target: api#/components/schemas/Base
              direction: toTarget
              properties:
                first: {source: name.nope}
              ignore: [name.first, id]
            - source: Holder
              target: api#/components/schemas/Base
              direction: toTarget
              properties:
                first: {source: id.nope}
              ignore: [name.nope, name.first, name]
            """ to
                listOf(
                    "RIALTO-P025 /mappings/0/properties/first/source",
                    "RIALTO-P025 /mappings/1/properties/first/source",
                    "RIALTO-P025 /mappings/1/ignore/0",
                ),
            // A property of a union is one of a variant; a schema need not declare every property it admits.
            """
            - source: Boxes
              target: api#/components/schemas/Base
              direction: toTarget
              properties:
                first: {source: name.first}
              variants: {h: a, p: a}
            - source: Boxes
              target: api#/components/schemas/Base
              direction: toTarget
              properties:
                first: {source: name.nope}
              variants: {h: a, p: a}
            - source: api#/components/schemas/Nested
              target: Item
              direction: toTarget
              properties:
                count: {source: inner.nope}
              ignore: [inner.other, inner.state, inner.open, inner.nstate, inner.three, inner.one, inner.num]
            """ to
                listOf(
                    "RIALTO-P050 /mappings/0/variants",
                    "RIALTO-P050 /mappings/0/variants",
                    "RIALTO-P025 /mappings/1/properties/first/source",
                    "RIALTO-P050 /mappings/1/variants",
                    "RIALTO-P050 /mappings/1/variants",
                ),
        )

    @Test
    fun `an open side names only the remedies that the mapping can declare (M3_5)`() {
        // given
        fun open(
            source: String,
            target: String,
            direction: String,
        ) = TYPES +
            """
            mappings:
              - source: $source
                target: $target
                direction: $direction
                properties: {open: {source: open}}
                ignore: [state]
            """.trimIndent()

        val schema = "api#/components/schemas/Levels"
        val closed = "ClosedOpen"

        // when
        val remedies =
            listOf(
                open(schema, closed, "toTarget"),
                open(schema, "Levels", "toTarget"),
                open(schema, "Levels", "both"),
                open(schema, closed, "both"),
                open(closed, schema, "both"),
            ).map { sections ->
                contract
                    .messages(sections)
                    .filter { "other values become" in it }
                    .map { it.substringAfter("become: ") }
            }

        // then
        assertThat(remedies).containsExactly(
            listOf("fallback"),
            listOf("fallback, or unknown: keep"),
            listOf("unknown: keep", "unknown: keep"),
            listOf("fallback"),
            listOf("converter.toSource, as fallback applies toward the target only"),
        )
    }

    @TestFactory
    fun `version stored names a property of the external side, toward an entity with a stored version (M2_9)`():
        List<DynamicTest> =
        cases(
            """
            - source: Thing
              target: Item
              direction: toTarget
              properties:
                count: {version: stored}
              ignore: [id, state, count, note, code, parent, child]
            """ to listOf("RIALTO-P025 /mappings/0/properties/count"),
            """
            - source: api#/components/schemas/Thing
              target: Item
              direction: toTarget
              properties:
                count: {source: count}
                nope: {version: stored}
              ignore: [id, child]
            """ to
                listOf(
                    "RIALTO-P025 /mappings/0/properties/nope",
                    "RIALTO-P025 /mappings/0/properties/nope",
                ),
            """
            - source: api#/components/schemas/Thing
              target: Thing
              direction: toTarget
              properties:
                id: {source: id}
                count: {version: stored}
                child: {source: child}
              ignore: [state, count, note, code, parent]
            """ to emptyList(),
        )

    /**
     * Returns one test per case, which checks that the mappings give exactly the expected findings.
     *
     * The mappings are written as YAML list entries.
     */
    @TestFactory
    fun `no entry fills a property without room for null from one that admits it (M3_12)`(): List<DynamicTest> {
        // given
        fun toTarget(
            properties: String,
            ignore: String = "[loose, outer, inside]",
            direction: String = "toTarget",
        ) = """
            - source: api#/components/schemas/Nulls
              target: NullsTarget
              direction: $direction
              properties: $properties
              ignore: $ignore
            """

        fun toSource(
            properties: String,
            ignore: String,
        ) = """
            - source: api#/components/schemas/Nulls
              target: NullsSource
              direction: toSource
              properties: $properties
              ignore: $ignore
            """

        // expect
        return cases(
            // text admits null in the schema.
            toTarget("{id: {source: id}, text: {source: text}}") to
                listOf("RIALTO-P051 /mappings/0/properties/text"),
            // A converter that is called with null decides what it becomes; one that skips it does not.
            toTarget("{id: {source: id}, text: {source: text, converter: {toTarget: parse, nulls: pass}}}") to
                emptyList(),
            toTarget("{id: {source: id}, text: {source: text, converter: {toTarget: parse}}}") to
                listOf("RIALTO-P051 /mappings/0/properties/text"),
            toTarget(
                "{id: {source: id}, text: {source: text, converter: {toSource: format, nulls: pass}}}",
                direction = "both",
            ) to listOf("RIALTO-P051 /mappings/0/properties/text"),
            toTarget("{id: {source: id}, text: {custom: true}}") to emptyList(),
            // A null on the path counts too: outer admits null.
            toTarget("{id: {source: outer.inner}, text: {custom: true}}", ignore = "[id, loose, inside]") to
                listOf("RIALTO-P051 /mappings/0/properties/id"),
            toTarget("{id: {source: inside.deep}, text: {custom: true}}", ignore = "[id, loose, outer]") to
                emptyList(),
            // A path the schema does not declare has no known nullability.
            toTarget(
                "{id: {source: inside.nope.deep}, text: {custom: true}}",
                ignore = "[id, loose, outer, inside.deep]",
            ) to emptyList(),
            // Toward the source: a required property, and one inside a value, that do not admit null.
            toSource(
                "{id: {source: id}, text: {source: text}, x: {source: outer.inner}}",
                ignore = "[loose, inside]",
            ) to listOf("RIALTO-P051 /mappings/0/properties/id", "RIALTO-P051 /mappings/0/properties/x"),
            // A property the schema does not require can leave a null out.
            toSource(
                "{id: {custom: true}, text: {source: text}, x: {source: loose}}",
                ignore = "[outer, inside]",
            ) to emptyList(),
            // A path the schema does not declare has no known nullability toward the source either.
            toSource(
                "{id: {custom: true}, text: {source: text}, x: {source: inside.nope}}",
                ignore = "[loose, outer, inside.deep]",
            ) to emptyList(),
            toSource(
                "{id: {custom: true}, text: {source: text}, x: {source: inside.nope.deep}}",
                ignore = "[loose, outer, inside.deep]",
            ) to emptyList(),
            // Nor does a property of a union, which only its variants declare; P050 is for its discriminator.
            """
            - source: api#/components/schemas/Nulls
              target: Pay
              direction: toTarget
              properties: {x: {source: text}}
            """ to listOf("RIALTO-P050 /mappings/0"),
        )
    }

    private fun cases(vararg cases: Pair<String, List<String>>): List<DynamicTest> =
        contract.cases(
            cases =
                cases.associate { (mappings, expected) ->
                    TYPES + "mappings:\n" + mappings.trimIndent() to
                        expected
                },
        )

    private companion object {
        const val TYPES = """
sources:
  api: {kind: openapi, path: api.json, version: 1.0.0, status: current}
  db: {kind: sql, path: schema.sql, dialect: postgresql}
types:
  Status: {kind: enum, members: [a, b]}
  Code: {kind: value, wraps: string}
  Name: {kind: value, properties: {first: {type: string, nullable: true}}}
  Child: {kind: entity, identity: [id], properties: {id: {type: uuid}, name: {type: string}}}
  Thing:
    kind: entity
    identity: [id]
    properties:
      id: {type: uuid}
      state: {type: Status, nullable: true}
      count: {type: int32, nullable: true}
      note: {type: string, nullable: true}
      code: {type: Code, nullable: true}
      parent: {type: Name, nullable: true}
      child: {type: Child, relation: reference, nullable: true}
  Item: {kind: value, properties: {count: {type: int32, nullable: true}}}
  Holder: {kind: value, properties: {name: {type: Name}, id: {type: string}}}
  Named: {kind: value, properties: {name: {type: Name}}}
  Boxes: {kind: union, discriminator: kind, variants: {h: Holder, p: PA}}
  ClosedOpen: {kind: value, properties: {open: {type: Status, nullable: true}}}
  ThingView: {kind: projection, source: Thing, properties: [id, count]}
  ViewOfView: {kind: projection, source: ThingView, properties: [id]}
  Level: {kind: enum, members: [a, b, c]}
  Open: {kind: enum, members: [a, b], extensible: true}
  Levels: {kind: value, properties: {state: {type: Level, nullable: true}, open: {type: Open, nullable: true}}}
  Enums:
    kind: value
    properties:
      inum: {type: Level, nullable: true}
      nullish: {type: Level, nullable: true}
      untyped: {type: Level, nullable: true}
      mixed: {type: Level, nullable: true}
  Stop: {kind: value, properties: {name: {type: string}}}
  Stops: {kind: value, properties: {plain: {type: list<Stop>}, holes: {type: list<Stop?>}}}
  Coded: {kind: value, properties: {state: {type: Code}}}
  Texts: {kind: value, properties: {state: {type: string, nullable: true}}}
  Lists:
    kind: value
    properties:
      items: {type: list<Level>, nullable: true}
      unique: {type: set<Level>, nullable: true}
      keyed: {type: "map<string, Level>", nullable: true}
  TextLists:
    kind: value
    properties:
      items: {type: list<string>, nullable: true}
      unique: {type: set<string>, nullable: true}
      keyed: {type: "map<string, string>", nullable: true}
  Nest: {kind: value, properties: {inner: {type: Levels, nullable: true}}}
  FlagView: {kind: value, properties: {set: {type: boolean, nullable: true}}}
  NullsTarget: {kind: value, properties: {id: {type: string}, text: {type: string}}}
  NullsSource:
    kind: value
    properties: {id: {type: string, nullable: true}, text: {type: string, nullable: true}, x: {type: string, nullable: true}}
  PA: {kind: value, properties: {x: {type: string, nullable: true}}}
  PB: {kind: value, properties: {y: {type: string, nullable: true}}}
  Pay: {kind: union, discriminator: kind, variants: {a: PA, b: PB}}
  PK: {kind: value, properties: {kind: {type: string}, level: {type: Level, nullable: true}}}
  Kinds: {kind: union, discriminator: kind, variants: {k: PK, b: PB}}
shapes:
  PatchName: {source: Name, partial: true, properties: {first: {role: caller}}}
  OpenOnly: {source: Levels, properties: {open: {role: caller}}}
storage:
  Thing:
    table: db#thing
    columns: {id: id, count: count}
    version: version
"""

        /** A union with a value and an enum as its variants. */
        const val ODD = "  Odd: {kind: union, discriminator: kind, variants: {n: Name, s: Status}}\n"

        const val SQL = "CREATE TABLE thing (id UUID PRIMARY KEY, count INT, version INT);\n"

        const val API = $$"""
{
  "openapi": "3.1.0",
  "info": {"title": "api", "version": "1.0.0"},
  "paths": {},
  "components": {
    "schemas": {
      "Thing": {
        "type": "object",
        "required": ["id"],
        "properties": {
          "id": {"type": "string"},
          "count": {"type": "integer"},
          "child": {"type": "string"}
        }
      },
      "Versioned": {"type": "object", "properties": {"count": {"type": "integer"}}},
      "Nulls": {
        "type": "object",
        "required": ["id", "text"],
        "properties": {
          "id": {"type": "string"},
          "text": {"type": ["string", "null"]},
          "loose": {"type": "string"},
          "outer": {"type": ["object", "null"], "required": ["inner"], "properties": {"inner": {"type": "string"}}},
          "inside": {"type": "object", "properties": {"deep": {"type": "string"}}}
        }
      },
      "Variant": {
        "type": "object",
        "required": ["kind", "x"],
        "properties": {"kind": {"type": "string"}, "x": {"type": "string"}}
      },
      "Flags": {
        "type": "object",
        "properties": {
          "flag": {"type": "boolean"},
          "oflag": {"type": "boolean", "nullable": true},
          "nflag": {"type": ["boolean", "null"]},
          "aflag": {"anyOf": [{"type": "boolean"}, {"type": "null"}]},
          "lflag": {"$ref": "#/components/schemas/Loop"}
        }
      },
      "Loop": {"$ref": "#/components/schemas/Loop"},
      "Three": {"discriminator": {"propertyName": "kind", "mapping": {"a": "A", "b": "B", "c": "C"}}},
      "A": {"type": "object", "properties": {"kind": {"type": "string"}}},
      "B": {"type": "object", "properties": {"kind": {"type": "string"}}},
      "C": {"type": "object", "properties": {"kind": {"type": "string"}}},
      "NullableThree": {"oneOf": [{"$ref": "#/components/schemas/Three"}, {"type": "null"}]},
      "OfThree": {"allOf": [{"$ref": "#/components/schemas/Three"}]},
      "KindedUnion": {
        "discriminator": {"propertyName": "kind"},
        "oneOf": [{"$ref": "#/components/schemas/Kinded"}, {"$ref": "#/components/schemas/Variant"}]
      },
      "Kinded": {"type": "object", "required": ["kind"], "properties": {"kind": {"type": "string", "enum": ["k"]}}},
      "PlainKinded": {"type": "object", "properties": {"kind": {"type": "string", "enum": ["k"]}}},
      "Typed": {"type": "object", "properties": {"type": {"type": "string", "enum": ["k"]}}},
      "Base": {"type": "object", "properties": {"first": {"type": "string"}}},
      "Diamond": {"allOf": [{"$ref": "#/components/schemas/Base"}, {"$ref": "#/components/schemas/Base"}]},
      "StateEnum": {"type": "string", "enum": ["a", "b", "c"]},
      "Narrowed": {"type": "object", "properties": {"state": {"$ref": "#/components/schemas/StateEnum", "enum": ["a"]}}},
      "Widened": {
        "type": "object",
        "properties": {"state": {"$ref": "#/components/schemas/StateEnum", "enum": ["a", "b", "c", "d"]}}
      },
      "PlainFirst": {"allOf": [
        {"properties": {"state": {"type": "string"}}},
        {"properties": {"state": {"type": "string", "enum": ["a"]}}}
      ]},
      "EnumFirst": {"allOf": [
        {"properties": {"state": {"type": "string", "enum": ["a"]}}},
        {"properties": {"state": {"type": "string"}}}
      ]},
      "Anything": true,
      "Broken": {"type": "object", "properties": {"x": {"$ref": "#/components/schemas/Gone"}}},
      "Levels": {
        "type": "object",
        "properties": {
          "state": {"type": "string", "enum": ["a", "b", "c"]},
          "open": {"type": "string"},
          "nstate": {"anyOf": [{"$ref": "#/components/schemas/StateEnum"}, {"type": "null"}]},
          "three": {"anyOf": [{"type": "string"}, {"type": "integer"}, {"type": "null"}]},
          "one": {"anyOf": [{"$ref": "#/components/schemas/StateEnum"}]},
          "num": {"type": "integer"}
        }
      },
      "Lists": {
        "type": "object",
        "properties": {
          "items": {"type": ["array", "null"], "items": {"$ref": "#/components/schemas/StateEnum"}},
          "unique": {"type": ["array", "null"]},
          "keyed": {"type": ["object", "null"], "additionalProperties": {"$ref": "#/components/schemas/StateEnum"}}
        }
      },
      "Enums": {
        "type": "object",
        "properties": {
          "inum": {"type": "integer", "enum": [1, 2]},
          "nullish": {"type": ["string", "null"], "enum": ["a", "b", "c", null]},
          "untyped": {"enum": ["a", "b", "c"]},
          "mixed": {"enum": ["a", 1]}
        }
      },
      "Pay": {
        "discriminator": {
          "propertyName": "kind",
          "mapping": {"a": "#/components/schemas/Base", "b": "#/components/schemas/Base"}
        }
      },
      "NoMap": {"discriminator": {"propertyName": "kind"}},
      "Holes": {
        "discriminator": {
          "propertyName": "kind",
          "mapping": {"a": "#/components/schemas/Gone", "b": "#Odd", "c": "A"}
        }
      },
      "Nested": {"type": "object", "properties": {"inner": {"$ref": "#/components/schemas/Levels"}}}
    }
  }
}
"""

        /** The mappings with enum members, each with the findings it must give (M3.5). */
        val ENUM_MEMBERS: Array<Pair<String, List<String>>> =
            arrayOf(
                """
                - source: api#/components/schemas/Levels
                  target: Levels
                  direction: both
                  properties:
                    state: {source: state, members: {a: a, b: a, c: c}}
                  ignore: [open, nstate, three, num, one]
                """ to
                    listOf(
                        "RIALTO-P050 /mappings/0/properties/state",
                        "RIALTO-P050 /mappings/0/properties/state/members",
                    ),
                // A converter converts in its own direction only; the other maps by its members (M2.4).
                """
                - source: api#/components/schemas/Levels
                  target: Levels
                  direction: both
                  properties:
                    state: {source: state, converter: {toTarget: parseState}}
                  ignore: [open, nstate, three, num, one]
                - source: api#/components/schemas/Levels
                  target: Levels
                  direction: toTarget
                  properties:
                    state: {source: state, converter: {toSource: showState}}
                  ignore: [open, nstate, three, num, one]
                """ to
                    listOf(
                        "RIALTO-P050 /mappings/0/properties/state",
                        "RIALTO-P050 /mappings/1/properties/state",
                    ),
                // With a converter back, the members need not be one-to-one.
                """
                - source: api#/components/schemas/Levels
                  target: Levels
                  direction: both
                  properties:
                    state: {source: state, members: {a: a, b: a, c: c}, converter: {toSource: showState}}
                  ignore: [open, nstate, three, num, one]
                - source: api#/components/schemas/Levels
                  target: Levels
                  direction: both
                  properties:
                    state: {source: state, converter: {toTarget: parseState, toSource: showState}}
                  ignore: [open, nstate, three, num, one]
                - source: api#/components/schemas/Levels
                  target: Levels
                  direction: toSource
                  properties:
                    state: {source: state, converter: {toSource: showState}}
                  ignore: [open, nstate, three, num, one]
                """ to emptyList(),
                """
                - source: api#/components/schemas/Levels
                  target: Levels
                  direction: toTarget
                  properties:
                    state: {source: state, members: {a: a, b: b, c: c}, unknown: keep}
                    open: {source: open, unknown: keep}
                  ignore: [nstate, three, one, num]
                """ to
                    listOf(
                        "RIALTO-P050 /mappings/0/properties/state/unknown",
                    ),
                """
                - source: api#/components/schemas/Levels
                  target: Levels
                  direction: toTarget
                  properties:
                    open: {source: open, members: {x: z}, fallback: a}
                  ignore: [state, nstate, three, one, num]
                """ to
                    listOf(
                        "RIALTO-P050 /mappings/0/properties/open/members/x",
                    ),
                """
                - source: api#/components/schemas/Levels
                  target: Levels
                  direction: toTarget
                  properties:
                    state: {source: nstate}
                  ignore: [nstate, open, state, three, one, num]
                - source: api#/components/schemas/Levels
                  target: Levels
                  direction: toTarget
                  properties:
                    state: {source: nstate, members: {a: a, b: b, c: c}}
                  ignore: [open, state, three, one, num]
                - source: api#/components/schemas/Levels
                  target: Levels
                  direction: toTarget
                  properties:
                    state: {source: three}
                  ignore: [open, state, nstate, one, num]
                - source: api#/components/schemas/Levels
                  target: Levels
                  direction: toTarget
                  properties:
                    state: {source: num}
                  ignore: [open, state, nstate, three, one]
                - source: api#/components/schemas/Levels
                  target: api#/components/schemas/Levels
                  direction: toTarget
                  properties:
                    state: {source: state, members: {a: a, b: b, c: c}}
                    open: {source: open}
                    nstate: {source: nstate, members: {a: a, b: b, c: c}}
                    three: {source: three}
                    one: {source: one}
                    num: {source: num}
                - source: api#/components/schemas/Levels
                  target: Levels
                  direction: toTarget
                  properties:
                    state: {source: one}
                  ignore: [open, state, nstate, three, num]
                - source: Levels
                  target: api#/components/schemas/Levels
                  direction: toTarget
                  properties:
                    state: {source: state, members: {a: a, b: b, c: c}}
                    open: {source: open, fallback: a}
                  ignore: [nstate, three, one, num]
                """ to
                    listOf(
                        // Ignoring a property that is mapped is an error, and the entry is still checked.
                        "RIALTO-P025 /mappings/0/ignore/0",
                        "RIALTO-P050 /mappings/0/properties/state",
                        // An integer is no enum, and corresponds to none (M3.13).
                        "RIALTO-P052 /mappings/3/properties/state",
                    ),
                // From 2019-09 on, the keywords next to a $ref count: the state of Narrowed is only a.
                """
                - source: api#/components/schemas/Narrowed
                  target: Levels
                  direction: toTarget
                  properties:
                    state: {source: state, members: {a: a}}
                  ignore: [open]
                """ to emptyList(),
                // An enum next to a $ref never widens the one it points at: d is no value of StateEnum.
                """
                - source: api#/components/schemas/Widened
                  target: Levels
                  direction: toTarget
                  properties:
                    state: {source: state, members: {a: a, b: b, c: c}}
                  ignore: [open]
                """ to emptyList(),
                """
                - source: api#/components/schemas/Widened
                  target: Levels
                  direction: toTarget
                  properties:
                    state: {source: state, members: {a: a, b: b, c: c, d: a}}
                  ignore: [open]
                """ to listOf("RIALTO-P050 /mappings/0/properties/state/members/d"),
                // The schemas of an allOf hold together, in either order: the state of both is the string a.
                """
                - source: api#/components/schemas/PlainFirst
                  target: Levels
                  direction: toTarget
                  properties:
                    state: {source: state, members: {a: a}}
                  ignore: [open]
                - source: api#/components/schemas/EnumFirst
                  target: Levels
                  direction: toTarget
                  properties:
                    state: {source: state, members: {a: a}}
                  ignore: [open]
                """ to emptyList(),
                """
                - source: api#/components/schemas/PlainFirst
                  target: Levels
                  direction: toTarget
                  properties:
                    state: {source: state}
                  ignore: [open]
                - source: api#/components/schemas/EnumFirst
                  target: Levels
                  direction: toTarget
                  properties:
                    state: {source: state}
                  ignore: [open]
                """ to listOf("RIALTO-P050 /mappings/0/properties/state", "RIALTO-P050 /mappings/1/properties/state"),
                // Two string schemas with enum are an enum mapping too: equal names do not correspond.
                """
                - source: api#/components/schemas/Levels
                  target: api#/components/schemas/Levels
                  direction: toTarget
                  properties:
                    state: {source: state}
                    open: {source: open}
                    nstate: {source: nstate}
                    three: {source: three}
                    one: {source: one}
                    num: {source: num}
                """ to listOf("RIALTO-P050 /mappings/0/properties/state", "RIALTO-P050 /mappings/0/properties/nstate"),
                // Only a string schema with enum is closed: an integer enum has the form of an integer, the null of a nullable
                // enum is no member, and a schema without type whose values are all strings is a string schema.
                """
                - source: api#/components/schemas/Enums
                  target: Enums
                  direction: toTarget
                  properties:
                    inum: {source: inum}
                    nullish: {source: nullish, members: {a: a, b: b, c: c}}
                    untyped: {source: untyped, members: {a: a, b: b, c: c}}
                    mixed: {source: mixed}
                """ to listOf("RIALTO-P052 /mappings/0/properties/inum"),
                """
                - source: api#/components/schemas/Enums
                  target: Enums
                  direction: toTarget
                  properties:
                    inum: {source: inum}
                    untyped: {source: untyped}
                    mixed: {source: mixed}
                  ignore: [nullish]
                """ to listOf("RIALTO-P050 /mappings/0/properties/untyped", "RIALTO-P052 /mappings/0/properties/inum"),
                // A shape has only the properties it selects: OpenOnly has no state to map onto that of the schema.
                """
                - source: OpenOnly
                  target: api#/components/schemas/Levels
                  direction: toTarget
                  properties:
                    open: {source: open, unknown: keep}
                  ignore: [state, nstate, three, one, num]
                """ to emptyList(),
            )

        /** The union mappings, each with the findings on its variants (M3.10). */
        val UNION_VARIANTS: Array<Pair<String, List<String>>> =
            arrayOf(
                """
                - source: api#/components/schemas/NoMap
                  target: Pay
                  direction: toTarget
                  variants: {A: a, C: b, B: z}
                - source: Pay
                  target: PA
                  direction: toTarget
                  variants: {a: a, b: b, c: c}
                - source: api#/components/schemas/A
                  target: PA
                  direction: toTarget
                  ignore: [x]
                - source: api#/components/schemas/C
                  target: PB
                  direction: toTarget
                  ignore: [y]
                """ to
                    listOf(
                        "RIALTO-P050 /mappings/0/variants/B",
                        "RIALTO-P050 /mappings/1/variants/c",
                    ),
                // Each value of the side the values come from has one counterpart, in each direction.
                """
                - {source: api#/components/schemas/Three, target: Pay, direction: toTarget, variants: {a: a, b: b, c: b}}
                - {source: api#/components/schemas/Three, target: Pay, direction: toSource, variants: {a: a, b: b}}
                - {source: api#/components/schemas/Three, target: Pay, direction: toSource, variants: {a: a}}
                - {source: api#/components/schemas/Three, target: Pay, direction: both, variants: {a: a, b: b, c: b}}
                - {source: Pay, target: api#/components/schemas/Three, direction: both, variants: {a: a, b: b}}
                - source: api#/components/schemas/A
                  target: PA
                  direction: both
                  ignore: [x]
                - source: api#/components/schemas/B
                  target: PB
                  direction: both
                  ignore: [y]
                - source: api#/components/schemas/C
                  target: PB
                  direction: both
                  ignore: [y]
                """ to
                    listOf(
                        "RIALTO-P050 /mappings/2/variants",
                        "RIALTO-P050 /mappings/3/variants/c",
                        "RIALTO-P050 /mappings/4/variants",
                    ),
                // A union mapping may be between two schemas. One that has its discriminator through allOf is a variant.
                """
                - {source: api#/components/schemas/Three, target: api#/components/schemas/NullableThree, direction: toTarget}
                - source: api#/components/schemas/Three
                  target: api#/components/schemas/Three
                  direction: toTarget
                  variants: {a: a, b: b, c: nada, nope: a}
                - {source: api#/components/schemas/OfThree, target: api#/components/schemas/OfThree, direction: toTarget}
                - {source: api#/components/schemas/Three, target: api#/components/schemas/OfThree, direction: toTarget}
                - {source: api#/components/schemas/Loop, target: api#/components/schemas/Loop, direction: toTarget}
                - {source: api#/components/schemas/A, target: api#/components/schemas/A, direction: toTarget}
                - {source: api#/components/schemas/B, target: api#/components/schemas/B, direction: toTarget}
                """ to
                    listOf(
                        "RIALTO-P050 /mappings/0",
                        "RIALTO-P050 /mappings/1/variants/c",
                        "RIALTO-P050 /mappings/1/variants/nope",
                    ),
                // Each pair of variants has a mapping of its own in each direction (M4.1): B toward PB, and PB toward B.
                """
                - {source: api#/components/schemas/Three, target: Pay, direction: toTarget, variants: {a: a, b: b, c: b}}
                - {source: Pay, target: api#/components/schemas/Three, direction: toTarget, variants: {a: a, b: b}}
                - source: api#/components/schemas/A
                  target: PA
                  direction: both
                  ignore: [x]
                - source: api#/components/schemas/C
                  target: PB
                  direction: toTarget
                  ignore: [y]
                - {source: api#/components/schemas/Three, target: Pay, direction: toSource, variants: {a: a, b: b}}
                """ to
                    listOf(
                        "RIALTO-P050 /mappings/0/variants/b",
                        "RIALTO-P050 /mappings/1/variants/b",
                        "RIALTO-P050 /mappings/4/variants/b",
                    ),
                // A variant is the schema the discriminator.mapping names, by a $ref or by name, or else the schema named
                // as the value: one that names none has no mapping of its own. A value the side lacks is reported once.
                """
                - {source: api#/components/schemas/Holes, target: Pay, direction: toTarget, variants: {a: a, b: b, c: a, z: b}}
                - source: api#/components/schemas/A
                  target: PA
                  direction: toTarget
                  ignore: [x]
                - {source: api#/components/schemas/NoMap, target: Pay, direction: toTarget, variants: {Nowhere: a}}
                """ to
                    listOf(
                        "RIALTO-P050 /mappings/0/variants/z",
                        "RIALTO-P050 /mappings/0/variants",
                        "RIALTO-P050 /mappings/0/variants",
                        "RIALTO-P050 /mappings/2/variants",
                    ),
            )
    }
}
