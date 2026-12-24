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

import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.ContractInfo
import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.Shape
import dev.buijs.rialto.core.model.api.ShapeProperty
import dev.buijs.rialto.core.model.api.ShapeRole
import dev.buijs.rialto.core.model.api.TypeDecl
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/**
 * Tests the export of shapes and projections, with their sources and the roles of their properties.
 *
 * It also covers what they take from their source.
 */
class ShapeExportTest : ExportTestBase() {
    @Test
    fun `a shape takes its roles and narrower constraints from its parameters`() {
        // when
        val contract =
            build(
                """
                @Entity
                data class Note(@Identity val id: UUID, val text: String, val tags: List<String>, val score: Int)

                /** A note as typed in. */
                @Shape(source = Note::class, partial = true)
                data class NoteInput(
                    @Role(RoleKind.APPLICATION, provider = "newNoteId") val id: UUID,
                    @Length(minLength = 1, maxLength = 80) @Pattern("^[a-z]+$") @Format("hostname") val text: String,
                    @Items(maxItems = 5, uniqueItems = true) val tags: List<String>,
                    @Range(maximum = "9") @Role(value = RoleKind.DERIVED) val score: Int,
                )

                @Shape(Note::class)
                data class NoteView(val text: String)
                """,
            ).valueOrFail()

        // then
        assertThat(contract.shapes).containsExactlyEntriesOf(
            mapOf(
                "NoteInput" to
                    Shape(
                        source = "Note",
                        partial = true,
                        description = "A note as typed in.",
                        properties =
                            mapOf(
                                "id" to ShapeProperty(role = ShapeRole.APPLICATION, provider = "newNoteId"),
                                "text" to
                                    ShapeProperty(
                                        role = ShapeRole.CALLER,
                                        minLength = 1,
                                        maxLength = 80,
                                        pattern = "^[a-z]+$",
                                        format = "hostname",
                                    ),
                                "tags" to ShapeProperty(role = ShapeRole.CALLER, maxItems = 5, uniqueItems = true),
                                "score" to ShapeProperty(role = ShapeRole.DERIVED, maximum = BigDecimal("9")),
                            ),
                    ),
                "NoteView" to
                    Shape(source = "Note", properties = mapOf("text" to ShapeProperty(role = ShapeRole.CALLER))),
            ),
        )
    }

    @Test
    fun `a role is an entry of RoleKind`() {
        // expect
        assertThat(
            findings(
                """
                @Entity
                data class Thing(@Identity val id: UUID, val name: String)

                @Shape(Thing::class)
                data class ThingInput(
                    @Role(RoleKind.ACTOR) val id: UUID,
                    @Role("APPLICATION") val name: String,
                )
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 ThingInput.id: @Role needs a role: $ROLES",
            "RIALTO-E003 ThingInput.name: @Role needs a role: $ROLES",
        )
    }

    @Test
    fun `a shape or projection declares the type and nullability its source has`() {
        // when
        val diagnostics = build(DERIVED).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-E001 PatchOrder.note: the type 'java.util.Optional<String>' has no contract type",
            "RIALTO-E003 Roles.id: @Role(APPLICATION) needs a provider: the application supplies the value",
            "RIALTO-E003 Roles.code: @Role(CALLER) has a provider, which only APPLICATION has",
            "RIALTO-E003 OrderView.city is never null, where Order.destination.city may be null",
            "RIALTO-E003 OrderView.town: the path destination.town ends at no property of Order",
            "RIALTO-E003 OrderView.code may be null, where Order.code may not",
            "RIALTO-E003 OrderView.total: its type is int64, where Order.total is decimal(10,2)",
            "RIALTO-E003 NewOrder.code: its type is int32, where Order.code is string",
            "RIALTO-E003 NewOrder.lines may be null, where Order.lines may not, unless the shape is partial",
            "RIALTO-E003 NewOrder.bogus: Order has no property bogus",
        )
        assertThat(diagnostics.mapNotNull { it.hint }).containsExactly(
            "A value that may be absent has a nullable type, such as String?",
            "Declare it as nullable",
            "Name a property of Order, or a path to one with @Source",
            "Declare it as never null",
            "Declare it with the type of Order.total",
            "Declare it with the type of Order.code",
            "Declare it as never null, or make the shape partial",
            "A shape holds properties of its source: take it out, or add it to Order",
        )
    }

    @Test
    fun `a second class of the name of a projection is reported, and held against no source`() {
        // expect
        assertThat(buildFiles(TWO_VIEWS).diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-E002 'OrderView' is exported as a type by two classes, " +
                "shipping.OrderView here and billing.OrderView at Billing.kt:10:1",
        )
    }

    @Test
    fun `projections whose sources go round in a circle are reported, and what only reaches the circle is not`() {
        // when
        val diagnostics = build(CIRCLE).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-E004 @Projection on Cycle1: its sources go round in a circle, Cycle1 → Cycle2 → Cycle1",
            "RIALTO-E004 @Projection on Cycle2: its sources go round in a circle, Cycle2 → Cycle1 → Cycle2",
        )
    }

    @Test
    fun `a property taken of a union of values or of an enum, which have none, is reported`() {
        // when
        val diagnostics = build(NO_PROPERTIES).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-E003 PayView.n: the path n ends at no property of Pay",
            "RIALTO-E003 LevelView.n: the path n ends at no property of Level",
            "RIALTO-E003 NewPay.n: Pay has no property n",
            "RIALTO-E003 NewLevel.n: Level has no property n",
        )
    }

    @Test
    fun `a shape may be a shape of a type of the base`() {
        // given
        val base =
            Contract(
                rialto = "1.0.0",
                info = ContractInfo("base", "1.0.0"),
                types =
                    mapOf(
                        "Note" to
                            TypeDecl.Entity(
                                identity = listOf("id"),
                                properties =
                                    mapOf(
                                        "id" to Property(type = "uuid"),
                                        "text" to Property(type = "string"),
                                    ),
                            ),
                    ),
            )

        // when
        val outcome = build("@Shape(Note::class)\ndata class NoteView(val text: String)", base = base)

        // then
        assertThat(outcome.valueOrFail().shapes["NoteView"]).isEqualTo(
            Shape(source = "Note", properties = mapOf("text" to ShapeProperty(role = ShapeRole.CALLER))),
        )
    }

    private companion object {
        /** Shapes and projections whose classes differ from their source. The code compiles with Kotlin 2.4.21. */
        val DERIVED =
            """
            @Entity
            data class Order(
                @Identity val id: UUID,
                val code: String,
                val note: String?,
                @Decimal(precision = 10, scale = 2) val total: BigDecimal,
                val destination: Place?,
                val lines: List<String>,
            )

            @ValueObject
            data class Place(val city: String, val street: String?)

            @Shape(source = Order::class)
            data class NewOrder(
                val code: Int,
                val note: String,
                val total: BigDecimal,
                val lines: List<String>?,
                val bogus: String,
            )

            @Shape(source = Order::class, partial = true)
            data class PatchOrder(val code: String?, val lines: List<String>?, val note: java.util.Optional<String>)

            @Projection(source = Order::class)
            data class OrderView(
                val id: UUID,
                @Source("destination.city") val city: String,
                @Source("destination.street") val street: String?,
                @Source("destination.town") val town: String?,
                val code: String?,
                val total: Long,
            )

            @Shape(source = Order::class)
            data class Roles(
                @Role(RoleKind.APPLICATION) val id: UUID,
                @Role(RoleKind.CALLER, provider = "p") val code: String,
            )
            """

        /**
         * Two projections with the same name in two packages, where the second has other properties.
         *
         * The code compiles with Kotlin 2.4.21.
         */
        val TWO_VIEWS =
            mapOf(
                "Billing.kt" to
                    "package billing\n\nimport dev.buijs.rialto.annotations.*\nimport java.util.UUID\n\n" +
                    "@Entity\ndata class Order(@Identity val id: UUID)\n\n" +
                    "@Projection(source = Order::class)\ndata class OrderView(val id: UUID)\n",
                "Shipping.kt" to
                    "package shipping\n\nimport billing.Order\nimport dev.buijs.rialto.annotations.*\n\n" +
                    "@Projection(source = Order::class)\ndata class OrderView(val id: Int, val other: String)\n",
            )

        /**
         * Two projections whose sources form a circle.
         *
         * Another projection and a shape lead into that circle. The code compiles with Kotlin 2.4.21.
         */
        val CIRCLE =
            """
            @Projection(source = Cycle2::class)
            data class Cycle1(val x: Int)

            @Projection(source = Cycle1::class)
            data class Cycle2(val x: Int)

            @Projection(source = Cycle1::class)
            data class Into(val x: Int)

            @Shape(source = Cycle1::class)
            data class NewCycle(val x: Int)
            """

        /** Projections and shapes of a union of values and of an enum. Neither source has properties to take. */
        val NO_PROPERTIES =
            """
            @Union("kind")
            sealed interface Pay

            data class Card(val n: String) : Pay

            data class Cash(val a: Int) : Pay

            @Projection(source = Pay::class)
            data class PayView(val n: String)

            @Shape(source = Pay::class)
            data class NewPay(val n: String)

            @Enumeration
            enum class Level { LOW, HIGH }

            @Projection(source = Level::class)
            data class LevelView(val n: String)

            @Shape(source = Level::class)
            data class NewLevel(val n: String)
            """
    }
}
