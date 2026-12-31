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
import org.junit.jupiter.api.DynamicTest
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

    private val contract by lazy { InlineContract(work = work, files = MappingCases.FILES) }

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
    fun `projections, shapes, enums and schemas are sides without findings of their own (M2_8)`(): List<DynamicTest> =
        cases(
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
                    MappingCases.TYPES.replace(
                        oldValue = "types:\n",
                        newValue = "types:\n${MappingCases.ODD}",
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
    fun `union variants correspond only as declared (M3_10)`(): List<DynamicTest> = cases(*MappingCases.UNION_VARIANTS)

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

    /**
     * Returns one test per case, which checks that the mappings give exactly the expected findings.
     *
     * The mappings are written as YAML list entries.
     */
    private fun cases(vararg cases: Pair<String, List<String>>): List<DynamicTest> =
        contract.cases(
            cases =
                cases.associate { (mappings, expected) ->
                    MappingCases.TYPES + "mappings:\n" + mappings.trimIndent() to
                        expected
                },
        )
}
