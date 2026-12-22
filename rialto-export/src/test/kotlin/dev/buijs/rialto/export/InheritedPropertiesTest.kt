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
import dev.buijs.rialto.core.api.model.TypeDecl
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** Tests the properties that an exported class takes from the constructors of its superclasses. */
class InheritedPropertiesTest : ExportTestBase() {
    @Test
    fun `an entity has the properties of its superclasses, the topmost first, with their annotations and KDoc`() {
        // when
        val types =
            buildFiles(
                mapOf(
                    "q/Base.kt" to
                        """
                        package q

                        import dev.buijs.rialto.annotations.Identity
                        import dev.buijs.rialto.annotations.Length
                        import java.util.UUID

                        private const val MAX = 40

                        abstract class BaseEntity(
                            /** What tells it apart. */
                            @Identity val id: UUID,
                        )

                        /** @property author who made it */
                        abstract class Auditable(id: UUID, @Length(maxLength = MAX) val author: String, note: String) : BaseEntity(id)
                        """.trimIndent(),
                    "Types.kt" to
                        HEADER +
                        """
                        /** @property code its code */
                        @Entity
                        class Shipment(id: UUID, author: String, val code: String) : q.Auditable(id, author, "none")
                        """.trimIndent(),
                ),
            ).valueOrFail().types

        // then
        val shipment = types.getValue("Shipment") as TypeDecl.Entity
        assertThat(shipment.identity).containsExactly("id")
        assertThat(shipment.properties.entries.map { it.toPair() }).containsExactly(
            "id" to Property("uuid", description = "What tells it apart."),
            "author" to Property("string", maxLength = 40, description = "who made it"),
            "code" to Property("string", description = "its code"),
        )
    }

    @Test
    fun `an overridden property is one property, as the class nearest declares it`() {
        // when
        val types =
            types(
                """
                abstract class Named(@Length(maxLength = 40) open val name: String?, val rank: Int)

                @ValueObject
                data class Person(val age: Int, @Length(maxLength = 9) override val name: String) : Named(name, 1)
                """,
            )

        // then: in the place of the first, with the type and the annotations of the last
        assertThat((types["Person"] as TypeDecl.Value).properties.entries.map { it.toPair() }).containsExactly(
            "name" to Property("string", maxLength = 9),
            "rank" to Property("int32"),
            "age" to Property("int32"),
        )
    }

    @Test
    fun `every variant of a union has the properties of the sealed class`() {
        // when
        val types =
            types(
                """
                @Union("kind")
                sealed class Payment(@Range(minimum = "0") val amount: Int)

                data class Card(val number: String) : Payment(1)

                data object Cash : Payment(0)
                """,
            )

        // then
        assertThat(names(types["Card"])).containsExactly("amount", "number")
        assertThat(names(types["Cash"])).containsExactly("amount")
    }

    @Test
    fun `a shape, a projection and a wrapper count the properties of a superclass too`() {
        // when
        val contract =
            build(
                """
                @Entity
                data class Order(@Identity val id: UUID, val city: String)

                abstract class Coded(@Role(RoleKind.STORAGE) val id: UUID)

                @Shape(source = Order::class)
                data class OrderInput(val city: String) : Coded(UUID.randomUUID())

                abstract class Placed(@Source("city") val place: String)

                @Projection(source = Order::class)
                data class OrderLine(val id: UUID) : Placed("")

                abstract class Text(val text: String)

                @ValueObject(wraps = true)
                class Code(text: String) : Text(text)
                """,
            ).valueOrFail()

        // then
        assertThat(
            contract.shapes
                .getValue("OrderInput")
                .properties.keys,
        ).containsExactly("id", "city")
        assertThat((contract.types["OrderLine"] as TypeDecl.Projection).paths)
            .isEqualTo(mapOf("place" to "city", "id" to "id"))
        assertThat((contract.types["Code"] as TypeDecl.Value).wraps).isEqualTo("string")
    }

    @Test
    fun `a superclass outside the sources is reported, also of a superclass, and Any is not`() {
        // expect
        assertThat(
            findings(
                """
                typealias Alias = Known

                abstract class Known(val a: Int) : lib.Base(a)

                @ValueObject
                class Direct(val b: Int) : Outside(b), Runnable

                @ValueObject
                class Indirect(val b: Int) : Known(b)

                @ValueObject
                class ByAlias(val b: Int) : Alias(b)

                @ValueObject
                class Plain(val b: Int) : Any()
                """,
            ),
        ).containsExactly(
            unknown("Direct", "Outside"),
            unknown("Indirect", "lib.Base"),
            unknown("ByAlias", "Alias"),
        )
    }

    @Test
    fun `a property of a type parameter of the superclass is no type of the contract, and reported once`() {
        // expect
        assertThat(
            findings(
                """
                abstract class Base<T>(val value: T)

                @ValueObject
                class Text(val a: Int) : Base<String>("")

                @ValueObject
                class Number(val b: Int) : Base<Int>(1)
                """,
            ),
        ).containsExactly("RIALTO-E001 Base.value: the type 'T' has no contract type")
    }

    @Test
    fun `an annotation on a superclass is held against the place of each class that inherits it`() {
        // expect
        assertThat(
            findings(
                """
                abstract class Base(@Identity val id: UUID)

                @Entity
                data class Order(val code: String) : Base(UUID.randomUUID())

                @ValueObject
                data class Address(val city: String) : Base(UUID.randomUUID())
                """,
            ),
        ).containsExactly("RIALTO-E003 Base.id: @Identity does not go on a property of a value")
    }

    @Test
    fun `a parameter that passes an inherited property on may have no annotation, as it would be lost`() {
        // expect
        assertThat(
            findings(
                """
                abstract class Base(val a: String, plain: Int)

                @ValueObject
                class Text(@Length(maxLength = 2) a: String, plain: Int) : Base(a, plain)
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 Text.a: a parameter without val or var declares no property",
            "RIALTO-E003 Text.plain: a parameter without val or var declares no property",
        )
    }

    private fun names(type: TypeDecl?): Set<String> = (type as TypeDecl.Value).properties.keys

    private fun unknown(
        name: String,
        superclass: String,
    ): String = "RIALTO-E003 $name: its superclass '$superclass' is not in the sources, so its properties are unknown"
}
