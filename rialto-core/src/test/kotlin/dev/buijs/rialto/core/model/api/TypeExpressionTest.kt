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

package dev.buijs.rialto.core.model.api

import dev.buijs.rialto.core.bundledSchema
import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.core.model.api.TypeExpression.ListOf
import dev.buijs.rialto.core.model.api.TypeExpression.MapOf
import dev.buijs.rialto.core.model.api.TypeExpression.Named
import dev.buijs.rialto.core.model.api.TypeExpression.Scalar
import dev.buijs.rialto.core.model.api.TypeExpression.SetOf
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class TypeExpressionTest {
    @Test
    fun `parses scalars, decimals and named types`() {
        // expect
        assertThat(TypeExpression.parse("zonedDateTime")).isEqualTo(Scalar("zonedDateTime"))
        assertThat(TypeExpression.parse("decimal(10,2)")).isEqualTo(Scalar("decimal", 10, 2))
        assertThat(TypeExpression.parse("decimal(38,38)")).isEqualTo(Scalar("decimal", 38, 38))
        assertThat(TypeExpression.parse("decimal(5,0)")).isEqualTo(Scalar("decimal", 5, 0))
        assertThat(TypeExpression.parse("Shipment")).isEqualTo(Named("Shipment"))
    }

    @Test
    fun `the scalars are those of the JSON Schema, and binary, which no wrapper holds`() {
        // given: the names in the pattern of the scalar that `wraps` takes
        val schema = bundledSchema()
        val pattern =
            ContractMapper.json
                .readTree(schema)
                .at($$"/$defs/scalar/pattern")
                .asString()
        val names = Regex("[a-z][A-Za-z0-9]+").findAll(pattern).map { it.value }.toSet()

        // expect
        assertThat(TypeExpression.SCALARS).isEqualTo(names + Scalar.BINARY)
    }

    @Test
    fun `parses collections with nullable elements`() {
        // expect
        assertThat(TypeExpression.parse("list<string?>"))
            .isEqualTo(ListOf(Scalar("string"), nullableElements = true))
        assertThat(TypeExpression.parse("map<uuid, Shipment>"))
            .isEqualTo(MapOf(Scalar("uuid"), Named("Shipment"), nullableValues = false))
        assertThat(TypeExpression.parse("map<uuid,Shipment>"))
            .isEqualTo(MapOf(Scalar("uuid"), Named("Shipment"), nullableValues = false))
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "decimal(2,3)",
            // Precision 1 to 38, no leading zeros, and no decimal(p) (K2.12).
            "decimal(39,2)",
            "decimal(0,0)",
            "decimal(010,2)",
            "decimal(5,02)",
            "decimal(10)",
            // More digits than an integer holds, which the JSON Schema allows.
            "decimal(99999999999,2)",
            "decimal(5,99999999999)",
            "map<boolean, string>",
            "string?",
            "list<>",
            "shipment",
            "set<decimal(2,3)>",
            "map<string>",
            "map<nope, string>",
            "map<string, nope>",
            "list<nope?>",
            // Collections do not nest (K2.12).
            "list<list<int32>>",
            "map<string, list<int32>>",
            // Written as is: no space around a type or inside it, except one after the comma of a map.
            " string",
            "string ",
            "list< string>",
            "map<string ,string>",
            "map<string,  string>",
            "list<string??>",
        ],
    )
    fun `rejects invalid expressions`(expression: String) {
        // expect
        assertThat(TypeExpression.parse(expression)).isNull()
    }

    @Test
    fun `parses sets and maps with nullable values, and names the types an expression refers to`() {
        // when
        val map = TypeExpression.parse("map<Status, Shipment?>")

        // then
        assertThat(TypeExpression.parse("set<Tag>")).isEqualTo(SetOf(Named("Tag"), nullableElements = false))
        assertThat(map).isEqualTo(MapOf(Named("Status"), Named("Shipment"), nullableValues = true))
        assertThat(map?.names()).containsExactly("Status", "Shipment")
        assertThat(parsed("list<Line>").names()).containsExactly("Line")
        assertThat(parsed("set<Tag>").names()).containsExactly("Tag")
        assertThat(Scalar("string").names()).isEmpty()
    }

    @Test
    fun `the single type of a collection is its element or value, of any other type the type itself`() {
        // given
        val expressions = listOf("list<Line>", "set<Tag?>", "map<Status, int32>", "Shipment", "string")

        // when
        val single = expressions.map { parsed(it).single }

        // then
        assertThat(
            single,
        ).containsExactly(Named("Line"), Named("Tag"), Scalar("int32"), Named("Shipment"), Scalar("string"))
    }

    @Test
    fun `only a decimal carries a precision and scale`() {
        // expect
        assertThat(Scalar("string")).matches { it.precision == null && it.scale == null }
    }

    private fun parsed(text: String): TypeExpression =
        requireNotNull(TypeExpression.parse(text)) { "'$text' is not a type" }
}
