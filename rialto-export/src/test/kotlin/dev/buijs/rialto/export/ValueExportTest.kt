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
import dev.buijs.rialto.core.model.api.TypeDecl
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * Tests the export of wrappers of one scalar, including a `@Decimal`.
 *
 * A wrapper is a value class or a class with `@ValueObject(wraps = true)`.
 */
class ValueExportTest : ExportTestBase() {
    @Test
    fun `an enum as a map key, wrappers with modifiers, value variants and nested enums`() {
        // when
        val types =
            types(
                """
                /** @property v The value. */
                @ValueObject
                internal
                value class Code(val v: String)

                @ValueObject
                data class Matrix(val cells: Map<Holder.Level, Int>, val level: Holder.Level, val f: String)

                object Holder {
                    enum class Level { low }
                }

                @Union("kind")
                sealed interface Shape

                @ValueObject
                data class Circle(val r: Int) : Shape

                @ValueObject
                data class Square(val side: Int) : Shape
                """,
            )

        // then
        assertThat(types["Code"]).isEqualTo(TypeDecl.Value(wraps = "string"))
        assertThat(types["Matrix"]).isEqualTo(
            TypeDecl.Value(
                properties =
                    mapOf(
                        "cells" to Property(type = "map<Level, int32>"),
                        "level" to Property(type = "Level"),
                        "f" to Property(type = "string"),
                    ),
            ),
        )
        assertThat(types["Level"]).isEqualTo(TypeDecl.Enum(members = listOf("low")))
        assertThat(types["Shape"]).isEqualTo(TypeDecl.Union("kind", mapOf("circle" to "Circle", "square" to "Square")))
    }

    @Test
    fun `a value class wraps decimal(p,s) with @Decimal on its parameter`() {
        // when
        val types =
            types(
                """
                @ValueObject
                value class Amount(@Decimal(precision = 10, scale = 2) val value: BigDecimal)

                @ValueObject
                value class Ratio(val value: BigDecimal)
                """,
            )

        // then
        assertThat(types["Amount"]).isEqualTo(TypeDecl.Value(wraps = "decimal(10,2)"))
        assertThat(types["Ratio"]).isEqualTo(TypeDecl.Value(wraps = "decimal"))
        assertThat(findings("@ValueObject\nvalue class Odd(@Decimal(precision = 10) val value: BigDecimal)"))
            .containsExactly("RIALTO-E003 Odd.value: @Decimal needs the argument scale")
    }

    @Test
    fun `a data class with @ValueObject(wraps = true) wraps its one scalar property, and anything else is reported`() {
        // expect
        assertThat(types("@ValueObject(wraps = true)\ndata class Email(val value: String)")["Email"])
            .isEqualTo(TypeDecl.Value(wraps = "string"))
        assertThat(
            findings(
                """
                @ValueObject(wraps = true)
                data class Two(val a: String, val b: String)

                @ValueObject(wraps = true)
                class Codes(vararg val codes: String)

                @ValueObject(invariant = "check", wraps = true)
                class NoConstructor
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 @ValueObject(wraps = true) on Two needs exactly one property, of a scalar",
            "RIALTO-E003 @ValueObject(wraps = true) on Codes needs exactly one property, of a scalar",
            "RIALTO-E003 @ValueObject on NoConstructor needs a primary constructor: its parameters are the properties",
        )
    }

    @Test
    fun `@ValueObject(wraps = true) needs a class with values of its own, as any value`() {
        // expect
        assertThat(
            findings(
                """
                @ValueObject(wraps = true)
                abstract class Bad(val value: String)

                @ValueObject(wraps = true)
                sealed class Worse(val value: String)
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 @ValueObject on Bad needs a class with values of its own: it is abstract",
            "RIALTO-E003 @ValueObject on Worse needs a class with values of its own: it is sealed",
        )
    }

    @Test
    fun `a wrapper of a value that may be null is reported, as the contract has no such wrapper`() {
        // when
        val diagnostics = build(NULLABLE_WRAPPERS).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-E001 MaybeEmail.value: a wrapper wraps a value, which cannot be null",
            "RIALTO-E001 MaybeCount.value: a wrapper wraps a value, which cannot be null",
        )
        assertThat(diagnostics.first().hint)
            .isEqualTo("A property of the type MaybeEmail that may be absent has a nullable type, such as String?")
    }

    private companion object {
        /** Wrappers of a nullable scalar, as a value class and as `@ValueObject(wraps = true)`. */
        val NULLABLE_WRAPPERS =
            """
            @ValueObject
            value class MaybeEmail(val value: String?)

            @ValueObject(wraps = true)
            data class MaybeCount(val value: Int?)
            """
    }
}
