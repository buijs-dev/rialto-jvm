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

import dev.buijs.rialto.core.model.api.ContractInfo
import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.PropertyDefault
import dev.buijs.rialto.core.model.api.PropertyDefaultPhase
import dev.buijs.rialto.core.model.api.TypeDecl
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal

/** Tests how the annotations of a class become types and shapes, and how a mistake in them is reported (`RIALTO-E`). */
class ExportScanTest : ExportTestBase() {
    @Test
    fun `an entity, a value and their properties carry every annotation of the domain profile`() {
        // when
        val types =
            types(
                """
                /**
                 * A booking.
                 *
                 * @property id Its identity.
                 * @see Other
                 */
                @Entity(aggregateRoot = true, invariant = "checkBooking")
                data class Booking(
                    @Identity val id: UUID,
                    @Range(minimum = "0.5", maximum = "10") @Default(value = "1", phase = Phase.BUSINESS) val weight: BigDecimal,
                    @Items(minItems = 1, maxItems = 3) val seats: Set<Int>,
                    @Format("email") val contact: String,
                    val extra: Map<String, Any?>,
                    val raw: JsonNode,
                    val notes: Map<UUID, String?>,
                    @Default("\"x\"", Phase.DECODE) val code: String,
                )

                @ValueObject(invariant = "checkAddress")
                data class Address(val street: String)

                @ValueObject
                data class Wrapped(val address: Address)
                """,
            )

        // then
        assertThat(types["Booking"]).isEqualTo(
            TypeDecl.Entity(
                identity = listOf("id"),
                aggregateRoot = true,
                invariant = "checkBooking",
                description = "A booking.",
                properties =
                    mapOf(
                        "id" to Property(type = "uuid", description = "Its identity."),
                        "weight" to
                            Property(
                                type = "decimal",
                                minimum = BigDecimal("0.5"),
                                maximum = BigDecimal("10"),
                                default =
                                    PropertyDefault(
                                        JsonMapper().readTree("1"),
                                        PropertyDefaultPhase.BUSINESS,
                                    ),
                            ),
                        "seats" to Property(type = "set<int32>", minItems = 1, maxItems = 3),
                        "contact" to Property(type = "string", format = "email"),
                        "extra" to Property(type = "json"),
                        "raw" to Property(type = "json"),
                        "notes" to Property(type = "map<uuid, string?>"),
                        "code" to
                            Property(
                                type = "string",
                                default =
                                    PropertyDefault(
                                        JsonMapper().readTree("\"x\""),
                                        PropertyDefaultPhase.DECODE,
                                    ),
                            ),
                    ),
            ),
        )
        assertThat(types["Address"]).isEqualTo(
            TypeDecl.Value(invariant = "checkAddress", properties = mapOf("street" to Property(type = "string"))),
        )
        assertThat(
            types["Wrapped"],
        ).isEqualTo(TypeDecl.Value(properties = mapOf("address" to Property(type = "Address"))))
    }

    @Test
    fun `without a base the contract has a name and a version of its own`() {
        // expect
        assertThat(
            build("@ValueObject\ndata class Thing(val id: UUID)").valueOrFail().info,
        ).isEqualTo(ContractInfo("exported", "0.1.0"))
    }

    @Test
    fun `an entity has an identity, a projection an exported source, a value class one scalar, a variant values`() {
        // expect
        assertThat(findings(RULES)).containsExactly(
            "RIALTO-E003 @Entity on Anonymous needs a property with @Identity, as an entity has an identity",
            "RIALTO-E004 @Projection on PlainView: 'example.Plain' is not an exported type or a type of the base",
            "RIALTO-E003 value class Home wraps 'Address', which is no scalar",
            "RIALTO-E003 value class Tags wraps 'List<String>', which is no scalar",
            "RIALTO-E003 Voucher, a variant of Payment, is sealed: a variant has values of its own",
            "RIALTO-E003 Coupon, a variant of Payment, is abstract: a variant has values of its own",
            "RIALTO-E003 @ValueObject on Base needs a class with values of its own: it is abstract",
            "RIALTO-E003 Amounts.a: @Decimal(precision = -5, scale = 2) is no decimal(p,s): $DECIMAL",
            "RIALTO-E003 Amounts.b: @Decimal(precision = 39, scale = 0) is no decimal(p,s): $DECIMAL",
            "RIALTO-E003 Amounts.c: @Decimal(precision = 2, scale = 3) is no decimal(p,s): $DECIMAL",
            "RIALTO-E003 Amounts.d: @Decimal(precision = 5, scale = -1) is no decimal(p,s): $DECIMAL",
        )
    }

    @Test
    fun `a class without a primary constructor is reported, and an object has no properties`() {
        // expect
        assertThat(
            findings(
                """
                @Entity
                class NoEntity

                @ValueObject
                interface NoValue

                @Projection(Thing::class)
                class NoProjection

                @Shape(Thing::class)
                class NoShape

                @Entity
                data class Thing(@Identity val id: UUID)

                @Enumeration
                interface Plain
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 @Entity on NoEntity needs a primary constructor: its parameters are the properties",
            "RIALTO-E003 @ValueObject on NoValue needs a primary constructor: its parameters are the properties",
            "RIALTO-E003 @Projection on NoProjection needs a primary constructor: its parameters are the properties",
            "RIALTO-E003 @Enumeration on Plain needs an enum class or a sealed interface of data objects",
            "RIALTO-E003 @Shape on NoShape needs a primary constructor: its parameters are the properties",
        )
        assertThat(types("@ValueObject\nobject Empty")["Empty"]).isEqualTo(TypeDecl.Value(properties = emptyMap()))
    }

    @Test
    fun `a finding about a property is at the line of its name, and one about a class at the line of the class`() {
        // when
        val diagnostics = build(LINES).diagnostics

        // then
        assertThat(diagnostics.map { "${it.location.line} ${it.message}" }).containsExactlyInAnyOrder(
            "17 Order.a: @Length(maxLength = \"x\") is not a count: 0 or more, or -1 for no bound",
            "18 Order.b: @Length has no argument maximum",
            "19 Order.c: @Pattern is written twice, but it is not repeatable",
            "20 Order.d: @Decimal is for a BigDecimal, not for 'String'",
            "21 Order.e: the type 'java.util.Optional<String>' has no contract type",
            "23 Order.f: @Length(maxLength = -2) is not a count: 0 or more, or -1 for no bound",
            "28 Price.amount: @Identity does not go on a property of a value",
            "32 @Entity on NoId needs a property with @Identity, as an entity has an identity",
            "36 NewOrder.a: its type is int32, where Order.a is string",
        )
    }

    @Test
    fun `a property is described by its tag in the documentation of its class, or else by its own documentation`() {
        // when
        val coded =
            types(
                """
                /**
                 * A code.
                 *
                 * @property code The code of the tag.
                 */
                @ValueObject
                data class Coded(
                    /** Its own, which the tag of the class goes before. */
                    val code: String,
                    /** The note. */
                    val note: String,
                    /** @see Other */
                    val other: String,
                    val bare: String,
                )
                """,
            )["Coded"] as TypeDecl.Value

        // then
        assertThat(coded.properties.mapValues { it.value.description })
            .containsExactlyEntriesOf(
                mapOf("code" to "The code of the tag.", "note" to "The note.", "other" to null, "bare" to null),
            )
    }

    private companion object {
        /**
         * Classes that break a rule of the export, although each compiles with Kotlin 2.4.21.
         *
         * - an entity without an identity
         * - a projection of a class that is not exported
         * - wrappers of a value and of a list
         * - a sealed and an abstract variant
         * - an abstract value
         * - decimals out of range
         */
        val RULES =
            """
            @Entity
            data class Anonymous(val name: String)

            data class Plain(val id: UUID)

            @Projection(source = Plain::class)
            data class PlainView(val id: UUID)

            @ValueObject
            data class Address(val city: String)

            @ValueObject
            @JvmInline
            value class Home(val address: Address)

            @ValueObject
            @JvmInline
            value class Tags(val values: List<String>)

            @Union("kind")
            sealed interface Payment

            sealed class Voucher(val code: String) : Payment

            data class Gift(val note: String) : Voucher("g")

            abstract class Coupon(val code: String) : Payment

            data class Cash(val amount: Int) : Payment

            @ValueObject
            abstract class Base(val a: Int)

            @ValueObject
            data class Amounts(
                @Decimal(-5, 2) val a: BigDecimal,
                @Decimal(39, 0) val b: BigDecimal,
                @Decimal(2, 3) val c: BigDecimal,
                @Decimal(5, -1) val d: BigDecimal,
            )
            """

        const val DECIMAL = "its precision is 1 to 38, and its scale 0 to the precision"

        /**
         * Mistakes on separate lines, below their classes, so each finding has its own line. The code starts on line
         * 14.
         */
        val LINES =
            """
            @Entity
            data class Order(
                @Identity val id: UUID,
                @Length(maxLength = "x") val a: String,
                @Length(maximum = 1) val b: String,
                @Pattern("x") @Pattern("y") val c: String,
                @Decimal(precision = 5, scale = 2) val d: String,
                val e: java.util.Optional<String>,
                @Length(maxLength = -2)
                val f: String,
            )

            @ValueObject
            data class Price(
                @Identity val amount: Int,
            )

            @Entity
            data class NoId(val x: Int)

            @Shape(source = Order::class)
            data class NewOrder(
                val a: Int,
            )
            """
    }
}
