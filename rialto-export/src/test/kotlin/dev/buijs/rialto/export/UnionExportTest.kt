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

/** Tests the export of unions, with their variants and the discriminator that tells the variants apart. */
class UnionExportTest : ExportTestBase() {
    @Test
    fun `a union of entities keeps its variants as they are exported`() {
        // when
        val types =
            types(
                """
                @Union("kind")
                sealed class Vehicle

                @Entity
                data class Car(@Identity val id: UUID) : Vehicle()

                @Variant(value = "bike")
                @Entity
                data class Bicycle(@Identity val id: UUID) : Vehicle()
                """,
            )

        // then
        assertThat(types["Vehicle"]).isEqualTo(TypeDecl.Union("kind", mapOf("car" to "Car", "bike" to "Bicycle")))
        assertThat(types["Car"]).isInstanceOf(TypeDecl.Entity::class.java)
    }

    @Test
    fun `a variant with its constructor at a later line is in the union`() {
        // when
        val types =
            types(
                """
                @Union("kind")
                sealed class Shape

                data class Circle(val radius: Int) : Shape()

                data class Triangle
                internal constructor(val base: Int, val height: Int) : Shape()
                """,
            )

        // then
        assertThat(types["Shape"])
            .isEqualTo(TypeDecl.Union("kind", mapOf("circle" to "Circle", "triangle" to "Triangle")))
    }

    @Test
    fun `a union needs two subtypes and a shape an exported source`() {
        // expect
        assertThat(
            findings(
                """
                @Union("kind")
                sealed interface Lonely

                data class Only(val kind: String) : Lonely

                @Union("kind")
                sealed interface Empty

                @Shape(Unknown::class)
                data class Input(val id: UUID)
                """,
            ),
        ).containsExactly(
            "RIALTO-E004 Union Lonely needs at least two subtypes",
            "RIALTO-E004 Union Empty needs at least two subtypes",
            "RIALTO-E004 @Shape on Input: 'Unknown' is not an exported type or a type of the base",
        )
    }

    @Test
    fun `a class exports one type, and a union one variant per discriminator value`() {
        // expect
        assertThat(findings(ONE_OF_EACH)).containsExactly(
            "RIALTO-E003 Both: @Entity and @ValueObject exclude each other: a class exports one type or shape",
            "RIALTO-E003 Payment: Card and CreditCard have the same discriminator value 'card'",
        )
    }

    @Test
    fun `a class the order of the sources puts first is placed as one put last`() {
        // when
        val first = findings("$CARD\n\n$PAY")
        val last = findings("$PAY\n\n$CARD")

        // then
        assertThat(first).containsExactly("RIALTO-E003 Card: @Union does not go on a variant of a union")
        assertThat(last).isEqualTo(first)
    }

    @Test
    fun `a variant is an entity or a value, and one of two unions is checked once`() {
        // expect
        assertThat(findings(TWO_UNIONS)).containsExactly(
            "RIALTO-E003 X.id: @Identity does not go on a property of a value",
            "RIALTO-E003 Coin, a variant of A, is an enum class: a variant is an entity or a value",
        )
    }

    @Test
    fun `a value class as a variant is reported, as it is written as the value it wraps`() {
        // expect
        assertThat(
            findings(
                """
                @Union("kind")
                sealed interface Owner

                @JvmInline
                value class UserId(val value: UUID) : Owner

                data class Team(val name: String) : Owner
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 UserId, a variant of Owner, is a value class: a variant is an object, and a value class is " +
                "written as the value it wraps",
        )
    }

    @Test
    fun `a union of a type that is not sealed is reported, as only a sealed type knows its variants`() {
        // expect
        assertThat(findings(OPEN_UNIONS)).containsExactly(
            "RIALTO-E003 @Union on Open needs a sealed interface or a sealed class",
            "RIALTO-E003 @Union on Abstract needs a sealed interface or a sealed class",
        )
    }

    @Test
    fun `a variant without a primary constructor is reported, and an object variant has no properties`() {
        // expect
        assertThat(
            findings(
                """
                @Union("kind")
                sealed interface Animal

                class Cat : Animal

                data object Fish : Animal

                data class Dog(val name: String) : Animal
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 Cat, a variant of Animal, needs a primary constructor: its parameters are the properties",
        )
        assertThat(types("@Union(\"kind\")\nsealed interface A\n\ndata object B : A\n\ndata object C : A")["B"])
            .isEqualTo(TypeDecl.Value(properties = emptyMap()))
    }

    private companion object {
        /** Unions on an interface and on an abstract class, neither of them sealed. */
        val OPEN_UNIONS =
            """
            @Union("kind")
            interface Open

            data class A(val a: String) : Open

            data class B(val b: String) : Open

            @Union("kind")
            abstract class Abstract

            data class C(val c: String) : Abstract()

            data class D(val d: String) : Abstract()
            """

        /** Two type annotations on one class, and two variants with the same discriminator value. */
        val ONE_OF_EACH =
            """
            @Entity
            @ValueObject
            data class Both(@Identity val id: UUID)

            @Union("method")
            sealed interface Payment

            data class Card(val number: String) : Payment

            @Variant("card")
            data class CreditCard(val number: String) : Payment
            """

        /** A variant of two unions, and an enum class as a variant. The code compiles with Kotlin 2.4.21. */
        val TWO_UNIONS =
            """
            @Union("kind")
            sealed interface A

            @Union("kind")
            sealed interface B

            data class X(@Identity val id: UUID, val plain: Int) : A, B

            data class Y(val a: Int) : A

            data class Z(val b: Int) : B

            enum class Coin : A { PENNY }
            """

        /** A union `Pay` with one variant. [CARD] adds a second variant, which is itself a union. */
        const val PAY = "@Union(\"kind\")\nsealed interface Pay\n\ndata class Cash(val amount: Int) : Pay"

        const val CARD = "@Union(\"method\")\nsealed interface Card : Pay"
    }
}
