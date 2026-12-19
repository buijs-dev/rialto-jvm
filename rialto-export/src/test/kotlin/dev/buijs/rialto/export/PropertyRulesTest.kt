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

import dev.buijs.rialto.core.api.model.Property
import dev.buijs.rialto.core.api.model.ShapeProperty
import dev.buijs.rialto.core.api.model.ShapeRole
import dev.buijs.rialto.core.api.model.TypeDecl
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/** Tests the export of the rules of a property: its bounds, its default, its presence and its relation. */
class PropertyRulesTest : ExportTestBase() {
    @Test
    fun `a default needs a value in JSON, which blank text is not, and a phase`() {
        // expect
        assertThat(
            findings(
                """
                @ValueObject
                data class Odd(
                    @Default(value = "{", phase = Phase.BUSINESS) val json: String,
                    @Default(value = " ", phase = Phase.DECODE) val blank: Int?,
                    @Default(value = "", phase = Phase.DECODE) val empty: Int,
                    @Default(value = "1", phase = Phase.LATER) val late: Int,
                    @Default(value = "1", phase = "DECODE") val text: Int,
                )
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 Odd.json: @Default needs a value in JSON and a phase: $PHASES",
            "RIALTO-E003 Odd.blank: @Default needs a value in JSON and a phase: $PHASES",
            "RIALTO-E003 Odd.empty: @Default(value = \"\") is empty",
            "RIALTO-E003 Odd.late: @Default needs a value in JSON and a phase: $PHASES",
            "RIALTO-E003 Odd.text: @Default needs a value in JSON and a phase: $PHASES",
        )
    }

    @Test
    fun `a rule of presence needs at least one member`() {
        // expect
        assertThat(
            findings(
                """
                @ValueObject
                data class Odd(
                    @RequiredWhen("kind") val maybe: String?,
                    @AbsentWhen(property = "kind", members = []) val none: String?,
                )
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 Odd.maybe: @RequiredWhen needs at least one member",
            "RIALTO-E003 Odd.none: @AbsentWhen needs at least one member",
        )
    }

    @Test
    fun `a rule names its property by name and its members by position`() {
        // when
        val types =
            types("@ValueObject\ndata class Rule(@AbsentWhen(property = \"kind\", \"a\", \"b\") val x: String?)")

        // then
        assertThat(types["Rule"]?.declared?.get("x")?.absentWhen).isEqualTo(mapOf("kind" to listOf("a", "b")))
    }

    @Test
    fun `a rule spreads an array of members with the spread operator`() {
        // when
        val rule = types(SPREAD)["Rule"]?.declared

        // then
        assertThat(rule?.get("tracking")?.requiredWhen).isEqualTo(mapOf("status" to listOf("shipped", "delivered")))
        assertThat(rule?.get("closedAt")?.absentWhen).isEqualTo(mapOf("status" to listOf("open", "draft")))
    }

    @Test
    fun `a count of -1 is no bound, and one below it is reported`() {
        // when
        val types =
            types(
                """
                @ValueObject
                data class Name(
                    @Length(-1, 80) val text: String,
                    @Items(minItems = -1, maxItems = 3) val tags: List<String>,
                    @Length(maxLength = -1) val free: String,
                    @Decimal(5, 2) val amount: BigDecimal,
                )
                """,
            )

        // then
        assertThat(types["Name"]).isEqualTo(
            TypeDecl.Value(
                properties =
                    mapOf(
                        "text" to Property(type = "string", maxLength = 80),
                        "tags" to Property(type = "list<string>", maxItems = 3),
                        "free" to Property(type = "string"),
                        "amount" to Property(type = "decimal(5,2)"),
                    ),
            ),
        )
        assertThat(findings("@ValueObject\ndata class Odd(@Length(minLength = -2) val name: String)"))
            .containsExactly(
                "RIALTO-E003 Odd.name: @Length(minLength = -2) is not a count: 0 or more, or -1 for no bound",
            )
    }

    @Test
    fun `a range has inclusive and exclusive bounds and a multiple, on a property and on a shape`() {
        // when
        val contract =
            build(
                """
                @Entity
                data class Line(
                    @Identity val id: UUID,
                    @Range(exclusiveMinimum = "0", exclusiveMaximum = "100", multipleOf = "0.5") val weight: BigDecimal,
                    @Range("1", "10", "0", "11", "1") val count: Int,
                )

                @Shape(Line::class)
                data class LineInput(@Range(exclusiveMinimum = "1", multipleOf = "1") val weight: BigDecimal)
                """,
            ).valueOrFail()

        // then
        assertThat(contract.types["Line"]?.declared).containsExactlyEntriesOf(
            mapOf(
                "id" to Property(type = "uuid"),
                "weight" to
                    Property(
                        type = "decimal",
                        exclusiveMinimum = BigDecimal("0"),
                        exclusiveMaximum = BigDecimal("100"),
                        multipleOf = BigDecimal("0.5"),
                    ),
                "count" to
                    Property(
                        type = "int32",
                        minimum = BigDecimal("1"),
                        maximum = BigDecimal("10"),
                        exclusiveMinimum = BigDecimal("0"),
                        exclusiveMaximum = BigDecimal("11"),
                        multipleOf = BigDecimal("1"),
                    ),
            ),
        )
        assertThat(contract.shapes["LineInput"]?.properties).containsExactlyEntriesOf(
            mapOf(
                "weight" to
                    ShapeProperty(
                        role = ShapeRole.CALLER,
                        exclusiveMinimum = BigDecimal("1"),
                        multipleOf = BigDecimal("1"),
                    ),
            ),
        )
        assertThat(findings("@ValueObject\ndata class Odd(@Range(multipleOf = \"half\") val weight: BigDecimal)"))
            .containsExactly("RIALTO-E003 Odd.weight: @Range(multipleOf = \"half\") is not a number")
    }

    @Test
    fun `a property is owned or referred to, not both`() {
        // expect
        assertThat(
            findings(
                """
                @Entity
                data class Part(@Identity val id: UUID)

                @Entity
                data class Machine(@Identity val id: UUID, @Owned @Reference val part: Part)
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 Machine.part: @Owned and @Reference exclude each other: a property is owned or referred to, " +
                "not both",
        )
    }

    private companion object {
        /** Members passed by position as an array spread with `*`, alone and after a single member. */
        val SPREAD =
            """
            @ValueObject
            data class Rule(
                @RequiredWhen("status", *arrayOf("shipped", "delivered")) val tracking: String?,
                @AbsentWhen("status", "open", *["draft"]) val closedAt: String?,
            )
            """
    }
}
