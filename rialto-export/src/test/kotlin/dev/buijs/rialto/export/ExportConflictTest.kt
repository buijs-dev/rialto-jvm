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
import dev.buijs.rialto.core.model.api.Shape
import dev.buijs.rialto.core.model.api.TypeDecl
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** Tests the findings for a name that is exported twice, or that is also declared in the base (`RIALTO-E002`). */
class ExportConflictTest : ExportTestBase() {
    @Test
    fun `a type in both the code and the base is reported at its class`() {
        // given
        val base =
            Contract(
                rialto = "1.0.0",
                info = ContractInfo("base", "1.0.0"),
                types = mapOf("Thing" to TypeDecl.Enum(members = listOf("a"))),
            )

        // when
        val outcome = build("@ValueObject\ndata class Thing(val id: UUID)", base = base)

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.message} ${it.location.line}" })
            .containsExactly(
                "RIALTO-E002 'Thing' is exported from code and declared under types in the base contract 15",
            )
    }

    @Test
    fun `an enum only referenced, and also in the base, is reported at the enum class`() {
        // given
        val base =
            Contract(
                rialto = "1.0.0",
                info = ContractInfo("base", "1.0.0"),
                types = mapOf("Mood" to TypeDecl.Enum(members = listOf("a"))),
            )

        // when
        val outcome = build("enum class Mood { calm }\n@ValueObject\ndata class Box(val mood: Mood)", base = base)

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.location}" }).containsExactly("RIALTO-E002 Types.kt:14:1")
    }

    @Test
    fun `a shape in both the code and the base is reported at its class`() {
        // given
        val base =
            Contract(
                rialto = "1.0.0",
                info = ContractInfo("base", "1.0.0"),
                shapes = mapOf("NewThing" to Shape(source = "Thing")),
            )

        // when
        val outcome = build(SHAPE_IN_BASE, base = base)

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.location} ${it.message}" }).containsExactly(
            "RIALTO-E002 Types.kt:18:1 'NewThing' is exported from code and declared under shapes in the base contract",
        )
    }

    @Test
    fun `a name that two classes export is reported at the second, with the first`() {
        // when
        val diagnostics = buildFiles(TWO_PACKAGES).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.location} ${it.message}" }).containsExactly(
            "RIALTO-E002 Shipping.kt:6:1 'Address' is exported as a type by two classes, " +
                "shipping.Address here and billing.Address at Billing.kt:6:1",
            "RIALTO-E002 Shipping.kt:11:1 'Status' is exported as a type by two classes, " +
                "shipping.Status here and billing.Status at Billing.kt:11:1",
            "RIALTO-E002 Shipping.kt:9:1 'NewAddress' is exported as a shape by two classes, " +
                "shipping.NewAddress here and billing.NewAddress at Billing.kt:9:1",
        )
        assertThat(diagnostics.map { it.hint }.distinct()).containsExactly(
            "The contract names a type by its simple name: rename one of them",
            "The contract names a shape by its simple name: rename one of them",
        )
    }

    private companion object {
        /** A shape `NewThing`, which the base of the test declares as well. */
        val SHAPE_IN_BASE =
            """
            @Entity
            data class Thing(@Identity val id: UUID)

            @Shape(Thing::class)
            data class NewThing(val id: UUID)
            """

        /**
         * A type, a shape and an enum that each exist under the same name in two packages.
         *
         * In each package, two properties refer to the enum.
         */
        val TWO_PACKAGES =
            mapOf(
                "Billing.kt" to
                    """
                    package billing

                    import dev.buijs.rialto.annotations.*

                    @ValueObject
                    data class Address(val street: String)

                    @Shape(Address::class)
                    data class NewAddress(val street: String)

                    enum class Status { open }

                    @ValueObject
                    data class Order(val status: Status, val again: Status)
                    """.trimIndent(),
                "Shipping.kt" to
                    """
                    package shipping

                    import dev.buijs.rialto.annotations.*

                    @ValueObject
                    data class Address(val city: String)

                    @Shape(Address::class)
                    data class NewAddress(val city: String)

                    enum class Status { sent }

                    @ValueObject
                    data class Parcel(val status: Status, val again: Status)
                    """.trimIndent(),
            )
    }
}
