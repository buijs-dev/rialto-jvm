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

import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.PropertyDefault
import dev.buijs.rialto.core.model.api.PropertyDefaultPhase
import dev.buijs.rialto.core.model.api.TypeDecl
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal

/**
 * Tests that the export reads Kotlin in every form of syntax it meets around and in an annotated class.
 *
 * A source it cannot read is reported as `RIALTO-E005`, instead of skipping what follows.
 */
class ExportSyntaxTest : ExportTestBase() {
    @Test
    fun `a character literal never starts a string or a block`() {
        // when
        val types =
            types(
                """
                fun isSpecial(c: Char) = c == '"' || c == '\'' || c == '{' || c == '('

                @ValueObject
                data class After(val name: String)
                """,
            )

        // then
        assertThat(types["After"]).isEqualTo(TypeDecl.Value(properties = mapOf("name" to Property(type = "string"))))
    }

    @Test
    fun `a raw string ends at the last quote of its closing quotes`() {
        // when
        val types =
            types(
                """
                @ValueObject
                data class Order(
                    @Default($Q"standard"$Q, Phase.DECODE) val speed: String,
                    @Pattern($Q^\d+$Q) val code: String,
                    val note: String,
                )

                @ValueObject
                data class Later(val name: String)
                """,
            )

        // then
        assertThat(types["Order"]).isEqualTo(
            TypeDecl.Value(
                properties =
                    mapOf(
                        "speed" to
                            Property(
                                type = "string",
                                default =
                                    PropertyDefault(
                                        JsonMapper().readTree("\"standard\""),
                                        PropertyDefaultPhase.DECODE,
                                    ),
                            ),
                        "code" to Property(type = "string", pattern = "^\\d+"),
                        "note" to Property(type = "string"),
                    ),
            ),
        )
        assertThat(types["Later"]).isEqualTo(TypeDecl.Value(properties = mapOf("name" to Property(type = "string"))))
    }

    @Test
    fun `an escape in a string literal reads as Kotlin reads it`() {
        // when
        val types =
            types(
                $$"""
                @ValueObject
                data class Escaped(@Pattern("^$${UNICODE_A}\t\\d\$x\'\"$") val text: String)
                """,
            )

        // then
        assertThat(types["Escaped"]?.declared?.get("text")?.pattern).isEqualTo($$"^A\t\\d$x'\"$")
    }

    @Test
    fun `a string template may hold quotes and braces of its own`() {
        // when
        val types =
            types(
                $$"""
                @Enumeration
                sealed interface Speed {
                    data object Fast : Speed { override val wire = "fast" }

                    fun open(): String = "${"{"}"

                    data object Slow : Speed { override val wire = "slow" }
                }
                """,
            )

        // then
        assertThat(types["Speed"]).isEqualTo(TypeDecl.Enum(members = listOf("fast", "slow")))
    }

    @Test
    fun `a block comment ends at its own close, also when nested`() {
        // when
        val types =
            types(
                """
                /* see /* nested */ the " sign */
                @ValueObject
                data class AfterComment(val name: String)
                """,
            )

        // then
        assertThat(
            types["AfterComment"],
        ).isEqualTo(TypeDecl.Value(properties = mapOf("name" to Property(type = "string"))))
    }

    @Test
    fun `an annotation may be qualified or have a use-site target`() {
        // when
        val types =
            types(
                """
                @dev.buijs.rialto.annotations.ValueObject
                data class Point(
                    @dev.buijs.rialto.annotations.Range(minimum = "0") val x: Int,
                    @param:Length(maxLength = 3) val code: String,
                    @field:Deprecated("old") @Length(minLength = 1) val name: String,
                )
                """,
            )

        // then
        assertThat(types["Point"]).isEqualTo(
            TypeDecl.Value(
                properties =
                    mapOf(
                        "x" to Property(type = "int32", minimum = BigDecimal("0")),
                        "code" to Property(type = "string", maxLength = 3),
                        "name" to Property(type = "string", minLength = 1),
                    ),
            ),
        )
    }

    @Test
    fun `a primary constructor may have a visibility and annotations of its own`() {
        // when
        val types =
            types(
                """
                @ValueObject
                data class Email private constructor(val address: String, val verified: Boolean)

                @Entity
                data class Account @Deprecated("old") internal constructor(@Identity val id: UUID)
                """,
            )

        // then
        assertThat(types["Email"]?.declared?.keys).containsExactly("address", "verified")
        assertThat(types["Account"]).isEqualTo(
            TypeDecl.Entity(identity = listOf("id"), properties = mapOf("id" to Property(type = "uuid"))),
        )
    }

    @Test
    fun `a default value may compare, and call a generic function`() {
        // when
        val types =
            types(
                """
                @ValueObject
                data class Flags(
                    val ok: Boolean = 1 < 2,
                    val big: Boolean = 2 > 1,
                    val tags: Map<String, Int> = emptyMap<String, Int>(),
                    val items: List<Int> = listOf(1, 2).filter { it > 1 },
                    val next: String,
                )
                """,
            )

        // then
        assertThat(types["Flags"]?.declared?.mapValues { it.value.type }).containsExactlyEntriesOf(
            mapOf(
                "ok" to "boolean",
                "big" to "boolean",
                "tags" to "map<string, int32>",
                "items" to "list<int32>",
                "next" to "string",
            ),
        )
    }

    @Test
    fun `the KDoc of a declaration is the comment right before it, never a license header`() {
        // when
        val types = buildFiles(mapOf("Types.kt" to LICENSED)).valueOrFail().types

        // then
        assertThat(types["Licensed"]).isEqualTo(TypeDecl.Value(properties = mapOf("a" to Property(type = "string"))))
        assertThat(types["Pay"]).isEqualTo(
            TypeDecl.Union(
                discriminator = "class",
                variants = mapOf("byCard" to "ByCard", "byCash" to "ByCash"),
                description = "A payment.",
            ),
        )
        assertThat(types["ByCard"]).isEqualTo(
            TypeDecl.Value(properties = mapOf("n" to Property(type = "string")), description = "By card."),
        )
    }

    @Test
    fun `an enum in the sealed form may be formatted over several lines`() {
        // when
        val types =
            types(
                """
                @Enumeration(extensible = true)
                sealed interface Speed {
                    val wire: kotlin.String

                    data object Standard :
                        Speed {
                        override val wire: kotlin.String = "standard"
                    }

                    data object Express : Speed {
                        override val wire: String
                            get() = "express"
                    }

                    data class Other(
                        override val wire: String,
                    ) : Speed
                }
                """,
            )

        // then
        assertThat(types["Speed"]).isEqualTo(TypeDecl.Enum(members = listOf("standard", "express"), extensible = true))
    }

    @Test
    fun `a value class may be declared inline, or as a value class`() {
        // when
        val types =
            types(
                """
                @ValueObject
                inline class Code(val v: String)

                @ValueObject
                @JvmInline
                value class Sku(val v: String)
                """,
            )

        // then
        assertThat(types["Code"]).isEqualTo(TypeDecl.Value(wraps = "string"))
        assertThat(types["Sku"]).isEqualTo(TypeDecl.Value(wraps = "string"))
    }

    @Test
    fun `the variants of a union may be nested in its body`() {
        // when
        val types =
            types(
                """
                @Union("kind")
                sealed interface Payment {
                    @ValueObject
                    data class Card(val number: String) : Payment

                    data class Cash(val amount: Int) : Payment
                }
                """,
            )

        // then
        assertThat(types["Payment"]).isEqualTo(TypeDecl.Union("kind", mapOf("card" to "Card", "cash" to "Cash")))
        assertThat(types["Card"]).isEqualTo(TypeDecl.Value(properties = mapOf("number" to Property(type = "string"))))
        assertThat(types["Cash"]).isEqualTo(TypeDecl.Value(properties = mapOf("amount" to Property(type = "int32"))))
    }

    @Test
    fun `a source with Windows line endings reads the same, at the same lines`() {
        // when
        val box = buildFiles(mapOf("Types.kt" to windows(BOX))).valueOrFail().types["Box"]
        val odd = buildFiles(mapOf("Types.kt" to windows("$BOX\n\n@ValueObject\ndata class Odd(val thread: Thread)")))

        // then
        assertThat(box).isEqualTo(
            TypeDecl.Value(
                properties = mapOf("size" to Property(type = "int32", description = "Its size.")),
                description = "A box.",
            ),
        )
        assertThat(odd.diagnostics.map { "${it.id} ${it.location.line} ${it.message}" })
            .containsExactly("RIALTO-E001 23 Odd.thread: the type 'Thread' has no contract type")
    }

    @Test
    fun `an expression goes on at the next line where Kotlin's grammar lets it, and so does a declaration`() {
        // when
        val types = types(LINES)

        // then
        assertThat(types["Code"]).isEqualTo(
            TypeDecl.Value(
                properties =
                    mapOf(
                        "code" to Property(type = "string", maxLength = 3),
                        "note" to Property(type = "list<string>", nullable = true),
                    ),
            ),
        )
    }

    @Test
    fun `a string, comment or constructor that is never closed is reported where it starts`() {
        // expect
        assertThat(lines("@ValueObject\ndata class Open(val name: String = \"never closed)"))
            .containsExactly("RIALTO-E005 15 A string literal is not closed")
        assertThat(lines("/* never closed\n@ValueObject\ndata class Hidden(val name: String)"))
            .containsExactly("RIALTO-E005 14 A comment is not closed")
        assertThat(lines("@ValueObject\ndata class Half(val name: String"))
            .containsExactly("RIALTO-E005 15 Half: ')' expected, but the file ends")
    }

    @Test
    fun `a line break after an infix name is reported on one line, with how to write it`() {
        // given
        val quotes = "\"".repeat(3)
        val kotlin = "val pair = \"a\" to\n    $quotes\n    raw\n    $quotes"

        // when
        val finding = build(kotlin).diagnostics.single()

        // then
        assertThat(finding.message).isEqualTo("a declaration expected, but found '\"\"\"…'")
        assertThat(finding.hint).startsWith("The export does not read on after the name of an infix function")
        listOf("class A\n]", "class\nA\n]", "val a = b\n]", "val a = 1\n]", "]").forEach {
            assertThat(build(it).diagnostics.single().hint).startsWith("Write it as the Kotlin of")
        }

        assertThat(
            buildFiles(mapOf("A.kt" to "fun\n]")).diagnostics.single().hint,
        ).startsWith("Write it as the Kotlin of")
        assertThat(build("val a = f(1) to\n]").diagnostics.single().hint).startsWith("The export does not read on")
    }

    @ParameterizedTest
    @ValueSource(strings = ["fun f() { @", "fun f() { @A", "fun f() { @field:", "fun f() { @a."])
    fun `code that ends in an annotation is reported as not closed`(kotlin: String) {
        // expect
        assertThat(lines(kotlin)).containsExactly("RIALTO-E005 14 '}' expected, but the file ends")
    }

    @Test
    fun `an annotation of Rialto inside code is reported, as the class it is on is not exported`() {
        // given
        val kotlin =
            """
            fun make() {
                @Shape(source = Box::class) data class Local(val a: Int)
                listOf(1).forEach { return@forEach }
                @Suppress("unused") val b = 1
            }

            class Holder {
                init { run({ @dev.buijs.rialto.annotations.ValueObject class Inner }) }
                val computed: Int get() { @field:Length val c = 1; return c }
            }
            """.trimIndent()
        val java =
            """
            class Service {
                Object made = make((@ValueObject Object) null);
                void run() { @ValueObject record Local(int a) {} }
            }
            """.trimIndent()

        // expect
        assertThat(lines(kotlin)).containsExactly(
            "RIALTO-E003 15 " + inCode("Shape"),
            "RIALTO-E003 21 " + inCode("ValueObject"),
            "RIALTO-E003 22 " + inCode("Length"),
        )
        assertThat(javaFindings(java)).containsExactly("RIALTO-E003 " + inCode("ValueObject"))
    }

    @Test
    fun `a declaration after super with a type and a label is read`() {
        // when
        val types =
            types(
                """
                interface B {
                    fun foo() = 1
                }

                class A : B {
                    val typed = super<B>@A.foo()

                    @ValueObject
                    class First(val c: Int)

                    val labelled = super@A.hashCode()

                    @ValueObject
                    class Second(val c: Int)

                    val plain = super<B>.foo()

                    @ValueObject
                    class Third(val c: Int)
                }
                """,
            )

        // then
        assertThat(types.keys).containsExactly("First", "Second", "Third")
    }

    @Test
    fun `an annotation of Rialto inside code is found after a name and in brackets, and a label is none`() {
        // given
        val found =
            listOf(
                "@Deprecated @ValueObject class X",
                "data @ValueObject class X(val a: Int)",
                "@[ValueObject] class X",
                "@[Suppress(\"a\", \"b\") ValueObject] class X",
                "@[kotlin.Deprecated dev.buijs.rialto.annotations.ValueObject] class X",
            )
        val none =
            listOf(
                "listOf(1).forEach ValueObject@{ return@ValueObject }",
                "listOf(1).forEach `a b`@{ return@`a b` }",
                "@[Suppress(ValueObject.NAME) Other<ValueObject, ValueObject>] class X",
            )

        // expect
        val finding = "RIALTO-E003 14 " + inCode("ValueObject")
        found.forEach { code -> assertThat(lines("fun f() { $code }")).describedAs(code).containsExactly(finding) }

        none.forEach { code -> assertThat(lines("fun f() { $code }")).describedAs(code).isEmpty() }
    }

    @ParameterizedTest
    @ValueSource(strings = ["fun f() { @[", "fun f() { @[A", "fun f() { @[A."])
    fun `code that ends in a list of annotations is reported as not closed`(kotlin: String) {
        // expect
        assertThat(lines(kotlin)).containsExactly("RIALTO-E005 14 ']' expected, but the file ends")
    }

    @Test
    fun `the KDoc of a parameter may stand after its annotations`() {
        // when
        val types = types("@ValueObject\ndata class Box(@Length(maxLength = 2) /** Its code. */ val code: String)")

        // then
        assertThat((types["Box"] as TypeDecl.Value).properties.getValue("code").description).isEqualTo("Its code.")
    }

    private fun inCode(annotation: String): String =
        "@$annotation is inside code, such as the body of a function, which the export does not read"

    /** Returns [kotlin] after [HEADER], with every line ending in `\r\n`. */
    private fun windows(kotlin: String): String = (HEADER + kotlin).replace("\n", "\r\n")

    /** Returns the findings of exporting [kotlin], each as its code, line and message. */
    private fun lines(kotlin: String): List<String> =
        build(kotlin).diagnostics.map { "${it.id} ${it.location.line} ${it.message}" }

    private companion object {
        /** Three quotes, which open and close a raw string. */
        const val Q = "\"\"\""

        /** Line breaks at places where the grammar of Kotlin allows one. `kotlinc` compiles this code. */
        val LINES =
            """
            val ready = true
            val total = 3

            fun label(n: Int): String = if (n > 0)
                "positive"
            else
                "other"

            val kind = when (total)
            {
                3 -> "three"
                else -> "other"
            }

            val small = total <
                10

            val counted = 1 in
                listOf(1)

            fun ((Int) -> Unit).twice() = Unit

            @ValueObject
            data class Code
            (
                @Length
                (maxLength = 3) val code: String,
                val note: List<String>
                    ?,
            )
            """

        /** The unicode escape of `A`, written in two parts because Kotlin would replace it when written as one. */
        const val UNICODE_A = "\\" + "u0041"

        /** A value with KDoc for itself and its property. After [HEADER], `data class` is on line 20. */
        val BOX =
            """
            /**
             * A box.
             *
             * @property size Its size.
             */
            @ValueObject
            data class Box(val size: Int)
            """.trimIndent()

        /** A whole source file whose license header, before the package, is a documentation comment. */
        val LICENSED =
            """
            /**
             * Copyright (c) 2026 Someone
             */
            package example

            import dev.buijs.rialto.annotations.*

            @ValueObject
            data class Licensed(val a: String)

            /** A payment. */
            @Union("class")
            sealed interface Pay

            /** By card. */
            data class ByCard(val n: String) : Pay

            data class ByCash(val a: Int) : Pay
            """.trimIndent()
    }
}
