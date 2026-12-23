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
import dev.buijs.rialto.core.model.api.TypeDecl
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.entry
import org.junit.jupiter.api.Test

/** Tests the contract type the export gives a property, and the hint for a type that has none. */
class PropertyTypeTest : ExportTestBase() {
    @Test
    fun `a Kotlin type without a contract type is reported, also inside a collection`() {
        // expect
        assertThat(
            findings(
                """
                @ValueObject
                data class Odd(
                    val thread: Thread,
                    val threads: List<Thread>,
                    val byThread: Map<Thread, String>,
                    val toThread: Map<String, Thread>,
                    val box: Optional<String>,
                    val things: Set<Thread>,
                )
                """,
            ),
        ).containsExactly(
            "RIALTO-E001 Odd.thread: the type 'Thread' has no contract type",
            "RIALTO-E001 Odd.threads: the type 'List<Thread>' has no contract type",
            "RIALTO-E001 Odd.byThread: the type 'Map<Thread,String>' has no contract type",
            "RIALTO-E001 Odd.toThread: the type 'Map<String,Thread>' has no contract type",
            "RIALTO-E001 Odd.box: the type 'Optional<String>' has no contract type",
            "RIALTO-E001 Odd.things: the type 'Set<Thread>' has no contract type",
        )
    }

    @Test
    fun `collections do not nest, and a map key is a scalar of the contract or an enum`() {
        // when
        val diagnostics = build(NESTED).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-E001 Nested.grid: the type 'List<List<String>>' has no contract type",
            "RIALTO-E001 Nested.index: the type 'Map<String,Map<String,Int>>' has no contract type",
            "RIALTO-E001 Nested.rows: the type 'Set<Map<UUID,Int>>' has no contract type",
            "RIALTO-E001 Nested.byFlag: the type 'Map<Boolean,Int>' has no contract type",
            "RIALTO-E001 Nested.byMoney: the type 'Map<Money,Int>' has no contract type",
            "RIALTO-E001 Nested.byCode: the type 'Map<Code,Int>' has no contract type",
            "RIALTO-E001 Nested.byMaybe: the type 'Map<String?,Int>' has no contract type",
        )
        assertThat(diagnostics.map { it.hint }).containsExactly(
            NESTED_HINT,
            NESTED_HINT,
            NESTED_HINT,
            KEY_HINT,
            KEY_HINT,
            KEY_HINT,
            KEY_HINT,
        )
    }

    @Test
    fun `a map key is a string, uuid, int32, int64 or date, or an enum, also one of the base`() {
        // when
        val keys = types(KEYS)["Keys"] as TypeDecl.Value
        val base = Contract(rialto = "1.0.0", info = ContractInfo("base", "1.0.0"), types = BASE_KEYS)
        val priced = build("@ValueObject\ndata class Priced(val byLevel: Map<Level, Int>)", base).valueOrFail()
        val unfit = build("@ValueObject\ndata class Priced(val byPrice: Map<Price, Int>)", base).diagnostics

        // then
        assertThat(keys.properties.mapValues { it.value.type }).containsExactly(
            entry("byStatus", "map<Status, int32>"),
            entry("byTier", "map<Tier, int32>"),
            entry("byDay", "map<date, int64>"),
            entry("documents", "list<json>"),
        )
        assertThat((priced.types["Priced"] as TypeDecl.Value).properties.getValue("byLevel").type)
            .isEqualTo("map<Level, int32>")
        assertThat(unfit.map { "${it.id} ${it.message} | ${it.hint}" }).containsExactly(
            "RIALTO-E001 Priced.byPrice: the type 'Map<Price,Int>' has no contract type | $KEY_HINT",
        )
    }

    @Test
    fun `a property may name a type of the base or a variant of a union`() {
        // given
        val base =
            Contract(
                rialto = "1.0.0",
                info = ContractInfo("base", "1.0.0"),
                types = mapOf("Address" to TypeDecl.Value(properties = mapOf("street" to Property(type = "string")))),
            )

        // when
        val types =
            build(
                kotlin =
                    """
                    @Union("kind")
                    sealed interface Payment

                    data class Card(val number: String) : Payment

                    data class Cash(val amount: Int) : Payment

                    @ValueObject
                    data class Receipt(val card: Card, val address: Address)
                    """,
                base = base,
            ).valueOrFail().types

        // then
        assertThat(types["Receipt"]).isEqualTo(
            TypeDecl.Value(
                properties = mapOf("card" to Property(type = "Card"), "address" to Property(type = "Address")),
            ),
        )
    }

    @Test
    fun `a class with only the annotations of other tools has no contract type`() {
        // expect
        assertThat(
            findings(
                """
                @Deprecated("old")
                data class Tag(val label: String)

                @ValueObject
                data class Post(val tag: Tag)
                """,
            ),
        ).containsExactly("RIALTO-E001 Post.tag: the type 'Tag' has no contract type")
    }

    @Test
    fun `a collection with the wrong number of type arguments has no contract type`() {
        // expect
        assertThat(
            findings("@ValueObject\ndata class Bad(val a: Map<String>, val b: List<String, Int>)"),
        ).containsExactly(
            "RIALTO-E001 Bad.a: the type 'Map<String>' has no contract type",
            "RIALTO-E001 Bad.b: the type 'List<String,Int>' has no contract type",
        )
        assertThat(types("@ValueObject\ndata class Loose(val byNumber: Map<Int, Any?>)")["Loose"]).isEqualTo(
            TypeDecl.Value(properties = mapOf("byNumber" to Property(type = "map<int32, json?>"))),
        )
    }

    @Test
    fun `a shape, an array or a typealias as a type has a hint of its own`() {
        // when
        val diagnostics =
            build(
                """
                typealias Code = String

                @ValueObject
                data class Line(val code: String)

                @Shape(Line::class)
                data class LineInput(val code: String)

                @ValueObject
                data class Order(
                    val input: LineInput,
                    val names: Array<String>,
                    val counts: IntArray,
                    val code: Code,
                    val codes: List<Code>,
                )
                """,
            ).diagnostics

        // then
        assertThat(diagnostics.map { "${it.message} | ${it.hint}" }).containsExactly(
            "Order.input: the type 'LineInput' has no contract type | " +
                "LineInput is a shape, which is no type: name its source, or another class annotated as a type",
            "Order.names: the type 'Array<String>' has no contract type | " +
                "An array has no contract type: use a List<String>",
            "Order.counts: the type 'IntArray' has no contract type | An array has no contract type: use a List<Int>",
            "Order.code: the type 'Code' has no contract type | " +
                "Code is a typealias, which the export does not read: write the type it stands for",
            "Order.codes: the type 'List<Code>' has no contract type | " +
                "Code is a typealias, which the export does not read: write the type it stands for",
        )
    }

    @Test
    fun `an Optional has no contract type, with a hint for a nullable type`() {
        // expect
        assertThat(build("@ValueObject\ndata class Odd(val box: java.util.Optional<String>)").diagnostics.single().hint)
            .isEqualTo("A value that may be absent has a nullable type, such as String?")
    }

    @Test
    fun `a vararg, a parameter that declares no property, and an inner class of a generic class are reported`() {
        // when
        val outcome =
            build(
                """
                @ValueObject
                class Odd(
                    vararg val codes: String,
                    note: String,
                    val item: Holder<String>.Item,
                )

                class Holder<T> {
                    inner class Item
                }
                """,
            )

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.location.line} ${it.message} (${it.hint})" })
            .containsExactly(
                "RIALTO-E003 17 Odd.note: a parameter without val or var declares no property " +
                    "(Declare it with val, or take it out of the constructor)",
                "RIALTO-E001 16 Odd.codes: a vararg is an array of String, which has no contract type (Use a List<String>)",
                "RIALTO-E001 18 Odd.item: the type 'Holder<String>.Item' has no contract type " +
                    "(Declare Item as a class that is not inner, or on its own)",
            )
    }

    private companion object {
        /** Collections in collections, and map keys that K2.12 refuses. The code compiles with Kotlin 2.4.21. */
        val NESTED =
            """
            @ValueObject
            data class Money(val amount: BigDecimal)

            @ValueObject
            @JvmInline
            value class Code(val value: String)

            @ValueObject
            data class Nested(
                val grid: List<List<String>>,
                val index: Map<String, Map<String, Int>>,
                val rows: Set<Map<UUID, Int>>,
                val byFlag: Map<Boolean, Int>,
                val byMoney: Map<Money, Int>,
                val byCode: Map<Code, Int>,
                val byMaybe: Map<String?, Int>,
            )
            """

        /** Map keys that K2.12 allows, and a list of JSON objects. The code compiles with Kotlin 2.4.21. */
        val KEYS =
            """
            enum class Status { OPEN }

            @Enumeration
            sealed interface Tier {
                data object Gold : Tier
            }

            @ValueObject
            data class Keys(
                val byStatus: Map<Status, Int>,
                val byTier: Map<Tier, Int>,
                val byDay: Map<LocalDate, Long>,
                val documents: List<Map<String, Any?>>,
            )
            """

        /** The types of a base contract, an enum and a value, to use as map keys. */
        val BASE_KEYS =
            mapOf(
                "Level" to TypeDecl.Enum(members = listOf("low")),
                "Price" to TypeDecl.Value(properties = mapOf("amount" to Property(type = "decimal"))),
            )

        const val NESTED_HINT =
            "A collection holds no collection (K2.12): hold the inner one in a class of its own, such as with @ValueObject"

        const val KEY_HINT =
            "A map key is never null, and is a string, uuid, int32, int64 or date of the contract, or an enum (K2.12)"
    }
}
