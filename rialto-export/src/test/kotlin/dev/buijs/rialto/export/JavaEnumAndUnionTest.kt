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

package dev.buijs.rialto.export

import dev.buijs.rialto.core.api.model.TypeDecl
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** Tests the export of closed and extensible Java enums, and of unions of records. */
class JavaEnumAndUnionTest : ExportTestBase() {
    @Test
    fun `a Java enum is a closed enum, and an extensible one needs the sealed form`() {
        // given
        val extensible = buildJava("@Enumeration(extensible = true)\nenum Open { A }").diagnostics.single()

        // when
        val types =
            javaTypes(
                """
                @Enumeration
                enum Color { RED, GREEN, BLUE; }

                enum Size { SMALL, LARGE }

                @ValueObject
                record Shirt(Color color, Size size) {}
                """,
            )

        // then
        assertThat(types["Color"]).isEqualTo(TypeDecl.Enum(members = listOf("RED", "GREEN", "BLUE")))
        assertThat(types["Size"]).isEqualTo(TypeDecl.Enum(members = listOf("SMALL", "LARGE")))
        assertThat((types["Shirt"] as TypeDecl.Value).properties.mapValues { it.value.type })
            .containsExactlyEntriesOf(mapOf("color" to "Color", "size" to "Size"))
        assertThat("${extensible.id} ${extensible.message} | ${extensible.hint}").isEqualTo(
            "RIALTO-E003 @Enumeration(extensible = true) on enum Open: an enum cannot hold an unknown value | " +
                "Declare a sealed interface with a record per member and record Other(String wire) implements Open",
        )
    }

    @Test
    fun `a wire that the enum itself gives is not read, so each record without its own is reported`() {
        // expect
        assertThat(
            javaFindings(
                """
                @Enumeration
                sealed interface Speed {
                    default String wire() { return getClass().getSimpleName(); }
                    record SameDay() implements Speed {}
                    record Express() implements Speed { public String wire() { return "express"; } }
                }
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 Speed.SameDay: its wire is the one of Speed, which the export does not compute",
        )
    }

    @Test
    fun `an enum in the sealed form takes the wire value of each record, or its name`() {
        // when
        val types =
            javaTypes(
                """
                @Enumeration(extensible = true)
                sealed interface Priority {
                    record Standard() implements Priority {
                        public String wire() { return "standard"; }
                    }

                    record Express() implements Priority {
                        @Override
                        public String wire() {
                            return "express";
                        }
                    }

                    record LastMinute() implements Priority {}

                    record Other(String wire) implements Priority {}
                }

                @Enumeration(extensible = true)
                sealed interface Qualified {
                    record A() implements Qualified {}

                    record Other(java.lang.String wire) implements Qualified {}
                }
                """,
            )

        // then
        assertThat(types["Priority"])
            .isEqualTo(TypeDecl.Enum(members = listOf("standard", "express", "lastMinute"), extensible = true))
        assertThat(types["Qualified"]).isEqualTo(TypeDecl.Enum(members = listOf("a"), extensible = true))
    }

    @Test
    fun `an enum in the sealed form reports what it cannot read, in the forms of Java`() {
        // when
        val diagnostics = buildJava(SEALED_MISTAKES).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message}" }).containsExactlyElementsOf(SHOWN_SEALED_MISTAKES)
        assertThat(diagnostics.map { it.hint }.distinct()).contains(
            "An enum in the sealed form: record Standard() implements NoOther " +
                "{ public String wire() { return \"standard\"; } }, and record Other(String wire) implements NoOther",
            "An enum in the sealed form: record Standard() implements Closed " +
                "{ public String wire() { return \"standard\"; } }",
        )
    }

    @Test
    fun `a union takes its records as variants, and reports a variant that is no record`() {
        // given
        val valid =
            """
            @Union(discriminator = "kind")
            sealed interface Figure permits Circle, Square, Dot {}

            record Circle(int radius) implements Figure {}

            @Variant("box")
            record Square(int side) implements Figure {}

            record Dot() implements Figure {}
            """

        // when
        val types = javaTypes(valid)

        // then
        assertThat(types["Figure"])
            .isEqualTo(TypeDecl.Union("kind", mapOf("circle" to "Circle", "box" to "Square", "dot" to "Dot")))
        assertThat(types["Dot"]).isEqualTo(TypeDecl.Value(properties = emptyMap()))
        assertThat(
            javaFindings(
                """
                @Union(discriminator = "kind")
                sealed interface Animal {}

                final class Cat implements Animal {}

                record Dog(String name) implements Animal {}
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 Cat, a variant of Animal, needs to be a record: its components are the properties",
        )
    }

    private companion object {
        val SEALED_MISTAKES =
            """
            @Enumeration(extensible = true)
            sealed interface NoOther {
                record A() implements NoOther {}
            }

            @Enumeration(extensible = true)
            sealed interface TwoOthers {
                record A() implements TwoOthers {}
                record Other(String wire) implements TwoOthers {}
                record Another(String wire) implements TwoOthers {}
            }

            @Enumeration(extensible = true)
            sealed interface Misnamed {
                record A() implements Misnamed {}
                record Unknown(String wire, int extra) implements Misnamed {}
            }

            @Enumeration
            sealed interface Closed {
                record A() implements Closed {}
                record Other(String wire) implements Closed {}
            }

            @Enumeration
            sealed interface Empty {}

            @Enumeration
            sealed interface Computed {
                record A() implements Computed { public String wire() { return name(); } }
                record B() implements Computed { public String wire() { return "same"; } }
                record C() implements Computed { public String wire() { return "same"; } }
                record D() implements Computed { public String wire() { String w = "d"; return w; } }
                final class Nested implements Computed {}
                record Helpers() {}
            }

            @Enumeration
            sealed interface Scattered {
                record A() implements Scattered {}
            }

            record Outside() implements Scattered {}
            """

        val SHOWN_SEALED_MISTAKES =
            listOf(
                "RIALTO-E003 @Enumeration(extensible = true) on NoOther needs record Other(String wire) for an unknown value",
                "RIALTO-E003 TwoOthers: exactly one record with components, Other, holds an unknown value",
                "RIALTO-E003 Misnamed.Unknown: the record with components for an unknown value is named Other",
                "RIALTO-E003 Misnamed.Unknown: needs exactly one component, String wire",
                "RIALTO-E003 Closed.Other: a record with components holds an unknown value, which only " +
                    "@Enumeration(extensible = true) allows",
                "RIALTO-E003 @Enumeration on Empty needs at least one record member",
                "RIALTO-E003 Computed.Nested: only records that implement Computed belong in the body of an enum",
                "RIALTO-E003 Computed.Helpers: only records that implement Computed belong in the body of an enum",
                "RIALTO-E003 Computed.A: wire is not a string literal",
                "RIALTO-E003 Computed.D: wire is not a string literal",
                "RIALTO-E003 Computed: B and C have the same wire value 'same'",
                "RIALTO-E003 Outside implements Scattered outside its body; nest the members in it",
            )
    }
}
