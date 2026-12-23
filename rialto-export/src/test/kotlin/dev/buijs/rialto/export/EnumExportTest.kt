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

import dev.buijs.rialto.core.model.api.TypeDecl
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** Tests the export of an enum class, and of the sealed form with its wire values and its `Other`. */
class EnumExportTest : ExportTestBase() {
    @Test
    fun `an enum class is exported when annotated or referenced, also with an annotation of another tool`() {
        // when
        val types =
            types(
                """
                /** The size. */
                @Enumeration
                enum class Size { small, large }

                @Deprecated("old")
                enum class Mood { calm }

                @Entity
                data class Box(@Identity val id: UUID, val mood: Mood, val moods: List<Mood>)
                """,
            )

        // then
        assertThat(
            types["Size"],
        ).isEqualTo(TypeDecl.Enum(members = listOf("small", "large"), description = "The size."))
        assertThat(types["Mood"]).isEqualTo(TypeDecl.Enum(members = listOf("calm")))
    }

    @Test
    fun `a closed enum in the sealed form takes its wire values, or the object names`() {
        // when
        val types =
            types(
                """
                @Enumeration
                sealed interface Speed {
                    val wire: String
                    val label: String get() = wire
                    fun describe() = wire
                    companion object

                    data object SameDay : Speed

                    data object Express : Speed { override val wire = "express" }
                }
                """,
            )

        // then
        assertThat(types["Speed"]).isEqualTo(TypeDecl.Enum(members = listOf("sameDay", "express")))
    }

    @Test
    fun `@Enumeration needs an enum class or the sealed form, and an enum class holds no unknown value`() {
        // expect
        assertThat(
            findings(
                "@Enumeration\ndata class NotAnEnum(val id: UUID)\n\n@Enumeration(extensible = true)\nenum class Open { a }",
            ),
        ).containsExactly(
            "RIALTO-E003 @Enumeration on NotAnEnum needs an enum class or a sealed interface of data objects",
            "RIALTO-E003 @Enumeration(extensible = true) on enum class Open: an enum class cannot hold an unknown value",
        )
    }

    @Test
    fun `an extensible enum in the sealed form exports its wire values and needs exactly one Other`() {
        // given
        val valid =
            """
            @Enumeration(extensible = true)
            sealed interface Priority {
                val wire: String
                data object Standard : Priority { override val wire = "standard" }
                data class Other(override val wire: String) : Priority
            }

            @Enumeration(extensible = true)
            sealed interface Qualified {
                data object A : Qualified
                data class Other(override val wire: kotlin.String) : Qualified
            }
            """

        // expect
        assertThat(types(valid)["Priority"]).isEqualTo(TypeDecl.Enum(members = listOf("standard"), extensible = true))
        assertThat(types(valid)["Qualified"]).isEqualTo(TypeDecl.Enum(members = listOf("a"), extensible = true))
        assertThat(
            findings(
                """
                @Enumeration(extensible = true)
                sealed interface NoOther {
                    data object A : NoOther
                }

                @Enumeration(extensible = true)
                sealed interface TwoOthers {
                    data object A : TwoOthers
                    data class Other(override val wire: String) : TwoOthers
                    data class Another(override val wire: String) : TwoOthers
                }

                @Enumeration(extensible = true)
                sealed interface Misnamed {
                    data object A : Misnamed
                    data class Unknown(override val wire: String, val extra: Int) : Misnamed
                }

                @Enumeration
                sealed interface Closed {
                    data object A : Closed
                    data class Other(override val wire: String) : Closed
                }

                @Enumeration(extensible = true)
                sealed interface Bare {
                    data object A : Bare
                    data class Other : Bare
                }

                @Enumeration(extensible = true)
                sealed interface Absent {
                    data object A : Absent
                    data class Other(override val wire: String?) : Absent
                }

                @Enumeration(extensible = true)
                sealed interface Numbered {
                    data object A : Numbered
                    data class Other(val wire: Int) : Numbered
                }
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 @Enumeration(extensible = true) on NoOther needs data class Other(override val wire: String) for an unknown value",
            "RIALTO-E003 TwoOthers: exactly one data class, Other, holds an unknown value",
            "RIALTO-E003 Misnamed.Unknown: the data class for an unknown value is named Other",
            "RIALTO-E003 Misnamed.Unknown: needs exactly one property, wire: String",
            "RIALTO-E003 Closed.Other: a data class holds an unknown value, which only @Enumeration(extensible = true) allows",
            "RIALTO-E003 Bare.Other: needs exactly one property, wire: String",
            "RIALTO-E003 Absent.Other: needs exactly one property, wire: String",
            "RIALTO-E003 Numbered.Other: needs exactly one property, wire: String",
        )
    }

    @Test
    fun `the wire of Other is the String its type stands for where it is written, also through an import alias`() {
        // given
        val header =
            "package example\n\nimport dev.buijs.rialto.annotations.*\nimport dev.buijs.rialto.annotations.Enumeration\n"
        val aliased =
            """
            import kotlin.String as Text

            @Enumeration(extensible = true)
            sealed interface Aliased {
                data object A : Aliased
                data class Other(override val wire: Text) : Aliased
            }
            """.trimIndent()
        val shadowed =
            """
            @Enumeration(extensible = true)
            sealed interface Shadowed {
                data object A : Shadowed
                data class Other(override val wire: String) : Shadowed
            }
            """.trimIndent()

        // expect
        assertThat(buildFiles(mapOf("Types.kt" to header + aliased)).valueOrFail().types["Aliased"])
            .isEqualTo(TypeDecl.Enum(members = listOf("a"), extensible = true))
        assertThat(
            buildFiles(mapOf("Types.kt" to header + shadowed, "String.kt" to header + "class String"))
                .diagnostics
                .map { "${it.id} ${it.message}" },
        ).containsExactly("RIALTO-E003 Shadowed.Other: needs exactly one property, wire: String")
    }

    @Test
    fun `an enum in the sealed form reports members it cannot read`() {
        // expect
        assertThat(
            findings(
                """
                @Enumeration
                sealed interface Empty

                @Enumeration
                sealed interface Computed {
                    data object A : Computed { override val wire = name() }
                    data object B : Computed { override val wire = "same" }
                    data object C : Computed { override val wire = "same" }
                    class Nested
                    data object Helpers
                }

                @Enumeration
                sealed interface Scattered {
                    data object A : Scattered
                }

                data object Outside : Scattered
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 @Enumeration on Empty needs at least one data object member",
            "RIALTO-E003 Computed.Nested: only data objects and data class Other that implement Computed belong in " +
                "the body of an enum",
            "RIALTO-E003 Computed.Helpers: only data objects and data class Other that implement Computed belong in " +
                "the body of an enum",
            "RIALTO-E003 Computed.A: wire is not a string literal",
            "RIALTO-E003 Computed: B and C have the same wire value 'same'",
            "RIALTO-E003 Outside implements Scattered outside its body; nest the members in it",
        )
    }

    @Test
    fun `a wire that the enum itself gives is not read, so each member without its own is reported`() {
        // expect
        listOf("val wire: String get() = name()", "val wire: String get() { return name() }").forEach { wire ->
            assertThat(
                findings(
                    """
                    @Enumeration
                    sealed interface Speed {
                        $wire
                        data object SameDay : Speed
                        data object Express : Speed { override val wire = "express" }
                    }
                    """,
                ),
            ).containsExactly(
                "RIALTO-E003 Speed.SameDay: its wire is the one of Speed, which the export does not compute",
            )
        }
    }

    @Test
    fun `a member of a sealed enum in another file is reported in that file, at its line`() {
        // expect
        assertThat(
            build(
                kotlin = "@Enumeration\nsealed interface Spread {\n    data object A : Spread\n}",
                other = "// 14\n// 15\ndata object B : Spread",
            ).diagnostics.map { "${it.location} ${it.message}" },
        ).containsExactly("Other.kt:16:1 B implements Spread outside its body; nest the members in it")
    }
}
