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

/** Tests the checks on the enums of a mapping, whose members correspond as an entry declares (M3.5). */
class MappingEnumChecksTest {
    @TempDir
    lateinit var work: Path

    private val contract by lazy { InlineContract(work = work, files = MappingCases.FILES) }

    @TestFactory
    fun `enum members correspond only as declared (M3_5)`(): List<DynamicTest> = cases(*MappingCases.ENUM_MEMBERS)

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

    @Test
    fun `an open side names only the remedies that the mapping can declare (M3_5)`() {
        // given
        fun open(
            source: String,
            target: String,
            direction: String,
        ) = MappingCases.TYPES +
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
