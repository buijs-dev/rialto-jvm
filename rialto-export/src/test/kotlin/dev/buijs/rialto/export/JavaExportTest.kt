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
import dev.buijs.rialto.core.model.api.Shape
import dev.buijs.rialto.core.model.api.ShapeProperty
import dev.buijs.rialto.core.model.api.ShapeRole
import dev.buijs.rialto.core.model.api.TypeDecl
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * Tests the export of Java records, enums and sealed interfaces annotated as docs/annotations.md describes.
 *
 * Java code exports the same contract as equivalent Kotlin code. A finding about Java code uses the words of Java.
 */
class JavaExportTest : ExportTestBase() {
    @Test
    fun `a record exports the type that the same data class exports`() {
        // when
        val java = javaTypes(JAVA_SHIPMENT)

        // then
        assertThat(java).isEqualTo(types(KOTLIN_SHIPMENT))
        assertThat((java["Shipment"] as TypeDecl.Entity).properties.mapValues { it.value.type })
            .containsEntry("count", "int32")
            .containsEntry("attributes", "json")
            .containsEntry("data", "bytes")
    }

    @Test
    fun `a class, an interface or an enum needs to be a record to have properties`() {
        // expect
        assertThat(
            javaFindings(
                """
                @Entity
                class NoEntity {}

                @ValueObject
                interface NoValue {}

                @Projection(source = Thing.class)
                class NoProjection {}

                @Shape(source = Thing.class)
                final class NoShape {}

                @Entity
                record Thing(@Identity UUID id) {}

                @Enumeration
                interface Plain {}

                @ValueObject
                enum NotRecord { A }
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 NotRecord: @ValueObject does not go on an enum class or a Java enum",
            "RIALTO-E003 @Entity on NoEntity needs to be a record: its components are the properties",
            "RIALTO-E003 @ValueObject on NoValue needs to be a record: its components are the properties",
            "RIALTO-E003 @Projection on NoProjection needs to be a record: its components are the properties",
            "RIALTO-E003 @Enumeration on Plain needs an enum or a sealed interface of records",
            "RIALTO-E003 @Shape on NoShape needs to be a record: its components are the properties",
        )
        assertThat(
            javaTypes("@ValueObject\nrecord Empty() {}")["Empty"],
        ).isEqualTo(TypeDecl.Value(properties = emptyMap()))
    }

    @Test
    fun `a record with @ValueObject(wraps = true) wraps its one scalar component`() {
        // when
        val types =
            javaTypes(
                """
                @ValueObject(wraps = true)
                record Email(String value) {}

                @ValueObject(wraps = true, invariant = "checkAmount")
                record Amount(@Decimal(precision = 10, scale = 2) BigDecimal value) {}

                @ValueObject(wraps = false)
                record Named(String value) {}
                """,
            )

        // then
        assertThat(types["Email"]).isEqualTo(TypeDecl.Value(wraps = "string"))
        assertThat(types["Amount"]).isEqualTo(TypeDecl.Value(wraps = "decimal(10,2)", invariant = "checkAmount"))
        assertThat(types["Named"]).isEqualTo(TypeDecl.Value(properties = mapOf("value" to Property(type = "string"))))
    }

    @Test
    fun `@ValueObject(wraps = true) on anything but one scalar component is reported`() {
        // expect
        assertThat(
            javaFindings(
                """
                @ValueObject(wraps = true)
                record Two(String a, String b) {}

                @ValueObject(wraps = true)
                record Known(Size size) {}

                @ValueObject(wraps = true)
                record Listed(List<String> values) {}

                @ValueObject(wraps = true)
                final class NoRecord {}

                @ValueObject(wraps = true)
                record MaybeCount(@Nullable int value) {}

                @Union(discriminator = "kind")
                interface Open {}

                record A(String a) implements Open {}

                record B(String b) implements Open {}

                enum Size { SMALL }
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 @ValueObject(wraps = true) on Two needs exactly one property, of a scalar",
            "RIALTO-E003 @ValueObject(wraps = true) on Known needs exactly one property, of a scalar",
            "RIALTO-E003 @ValueObject(wraps = true) on Listed needs exactly one property, of a scalar",
            "RIALTO-E003 @ValueObject on NoRecord needs to be a record: its components are the properties",
            "RIALTO-E001 MaybeCount.value: a wrapper wraps a value, which cannot be null",
            "RIALTO-E003 @Union on Open needs a sealed interface or a sealed class",
        )
    }

    @Test
    fun `a component is nullable with an annotation Nullable, on the component or on its type`() {
        // when
        val properties =
            (
                javaTypes(
                    """
                    @ValueObject
                    record Maybe(
                        @Nullable String plain,
                        java.lang.@Nullable String typeUse,
                        List<@Nullable String> elements,
                        @jakarta.annotation.Nullable List<String> list,
                        @Nullable Integer boxed
                    ) {}
                    """,
                )["Maybe"] as TypeDecl.Value
            ).properties

        // then
        assertThat(properties.mapValues { "${it.value.type} ${it.value.nullable}" }).containsExactlyEntriesOf(
            mapOf(
                "plain" to "string true",
                "typeUse" to "string true",
                "elements" to "list<string?> false",
                "list" to "list<string> true",
                "boxed" to "int32 true",
            ),
        )
    }

    @Test
    fun `an Optional or a nullable primitive has no contract type, with a hint for what does`() {
        // when
        val diagnostics =
            buildJava(
                "@ValueObject\nrecord Wrong(java.util.Optional<String> maybe, @Nullable int count) {}",
            ).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message} | ${it.hint}" }).containsExactly(
            "RIALTO-E001 Wrong.maybe: the type 'java.util.Optional<String>' has no contract type | " +
                "A value that may be absent has @Nullable, such as @Nullable String",
            "RIALTO-E001 Wrong.count: the primitive 'int' cannot be null | " +
                "Use its wrapper type, such as Integer for int, for a property that may be absent",
        )
    }

    @Test
    fun `a projection and a shape name their source with a class literal`() {
        // when
        val contract =
            buildJava(
                """
                @Entity
                record Thing(@Identity UUID id, String name, int size) {}

                @Projection(source = Thing.class)
                record Summary(@Source("name") String title, int size) {}

                @Shape(source = Thing.class, partial = true)
                record CreateThing(@Role(value = RoleKind.APPLICATION, provider = "newId") UUID id, @Length(maxLength = 5) String name) {}
                """,
            ).valueOrFail()

        // then
        assertThat(contract.types["Summary"])
            .isEqualTo(TypeDecl.Projection(source = "Thing", paths = mapOf("title" to "name", "size" to "size")))
        assertThat(contract.shapes["CreateThing"]).isEqualTo(
            Shape(
                source = "Thing",
                partial = true,
                properties =
                    mapOf(
                        "id" to ShapeProperty(role = ShapeRole.APPLICATION, provider = "newId"),
                        "name" to ShapeProperty(role = ShapeRole.CALLER, maxLength = 5),
                    ),
            ),
        )
    }

    @Test
    fun `a record and a Kotlin class of one name are reported, as are two values of one discriminator`() {
        // expect
        assertThat(
            buildJava(
                java =
                    """
                    @ValueObject
                    record Address(String street) {}

                    @Union(discriminator = "method")
                    sealed interface Payment permits Card, CreditCard {}

                    record Card(String number) implements Payment {}

                    @Variant("card")
                    record CreditCard(String number) implements Payment {}
                    """,
                kotlin = "@ValueObject\ndata class Address(val city: String)",
            ).diagnostics.map { "${it.id} ${it.location} ${it.message}" },
        ).containsExactly(
            "RIALTO-E002 Types.java:15:1 'Address' is exported as a type by two classes, " +
                "example.Address here and example.Address at Other.kt:15:1",
            "RIALTO-E003 Types.java:18:1 Payment: Card and CreditCard have the same discriminator value 'card'",
        )
    }

    @Test
    fun `a Java source that does not read is reported at its line, with a hint in the words of Java`() {
        // when
        val finding = buildJava("@ValueObject\nrecord Broken(String a String b) {}").diagnostics.single()

        // then
        assertThat("${finding.id} ${finding.location.line} ${finding.message} | ${finding.hint}").isEqualTo(
            "RIALTO-E005 15 Broken: ')' expected, but found 'String' | " +
                "Write it as the Java of docs/annotations.md: every form there is read",
        )
    }

    @Test
    fun `the example of the documentation exports the same contract from Java as from Kotlin`() {
        // when
        val java = buildFiles(mapOf("Example.java" to docsExample("java"))).valueOrFail()
        val kotlin = buildFiles(mapOf("Example.kt" to docsExample("kotlin"))).valueOrFail()

        // then
        assertThat(java.types)
            .isEqualTo(kotlin.types)
            .containsOnlyKeys("WarehouseId", "Warehouse", "Money", "Status", "Shipment", "ShipmentLine")
        assertThat(java.shapes).isEqualTo(kotlin.shapes).containsOnlyKeys("NewShipment")
    }

    @Test
    fun `an array as a type has a hint for the list to declare`() {
        // when
        val diagnostics =
            buildJava(
                "@ValueObject\nrecord Order(String[] names, int[] counts, String... rest) {}",
            ).diagnostics

        // then
        assertThat(diagnostics.map { "${it.message} | ${it.hint}" }).containsExactly(
            "Order.names: the type 'String[]' has no contract type | An array has no contract type: use a List<String>",
            "Order.counts: the type 'int[]' has no contract type | " +
                "An array has no contract type: use a List of its wrapper type, such as List<Integer>",
            "Order.rest: the type 'String[]' has no contract type | An array has no contract type: use a List<String>",
        )
    }

    @Test
    fun `an array or a vararg of an inner class of a generic class keeps the arguments of the outer class`() {
        // when
        val diagnostics =
            buildJava(
                """
                @ValueObject
                record Odd(Holder<String>.Item[] items, Holder<String>.Item... rest) {}

                class Holder<T> {
                    class Item {}
                }
                """,
            ).diagnostics

        // then
        assertThat(diagnostics.map { "${it.message} | ${it.hint}" }).containsExactly(
            "Odd.items: the type 'Holder<String>.Item[]' has no contract type | " +
                "Declare Item as a class that is not inner, or on its own",
            "Odd.rest: the type 'Holder<String>.Item[]' has no contract type | " +
                "Declare Item as a class that is not inner, or on its own",
        )
    }

    @Test
    fun `a record is held to the rules of the contract as a Kotlin class is`() {
        // expect
        assertThat(
            javaFindings(
                """
                @Union(discriminator = "kind")
                sealed interface Payment permits Voucher, Cash {}

                sealed interface Voucher extends Payment permits Gift {}

                record Gift(String note) implements Voucher {}

                record Cash(int amount) implements Payment {}

                @Entity
                record Order(@Identity UUID id, @Nullable Place destination) {}

                @ValueObject
                record Place(String city) {}

                @Projection(source = Order.class)
                record OrderView(UUID id, @Source("destination.city") String city) {}

                @ValueObject
                record Keyed(Map<Boolean, Integer> byFlag, List<List<String>> grid) {}
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 Voucher, a variant of Payment, is sealed: a variant has values of its own",
            "RIALTO-E001 Keyed.byFlag: the type 'Map<Boolean,Integer>' has no contract type",
            "RIALTO-E001 Keyed.grid: the type 'List<List<String>>' has no contract type",
            "RIALTO-E003 OrderView.city is never null, where Order.destination.city may be null",
        )
    }

    @Test
    fun `a component takes the annotations of its place, as a property of Kotlin does`() {
        // expect
        assertThat(
            javaFindings(
                """
                @ValueObject(wraps = true)
                record Email(@Length(maxLength = 3) String value) {}

                @ValueObject
                record Line(@Identity UUID id, @Decimal(precision = 10, scale = 2) String code) {}
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 Email.value: @Length does not go on the property of a wrapper",
            "RIALTO-E003 Line.id: @Identity does not go on a property of a value",
            "RIALTO-E003 Line.code: @Decimal is for a BigDecimal, not for 'String'",
        )
    }

    private companion object {
        val JAVA_SHIPMENT =
            """
            /**
             * A shipment.
             *
             * @param id the identity
             * @param code the code
             */
            @Entity(aggregateRoot = true, invariant = "checkShipment")
            public record Shipment(
                @Identity UUID id,
                @Length(minLength = 1, maxLength = 8) @Pattern("^[A-Z]+") String code,
                int count,
                long total,
                short small,
                double ratio,
                float rate,
                boolean active,
                Integer boxed,
                @Nullable String note,
                List<@Nullable String> tags,
                Set<Long> numbers,
                Map<String, Integer> counts,
                Map<String, @Nullable Object> attributes,
                Map<String, Object> values,
                Object anything,
                byte[] data,
                @Decimal(precision = 10, scale = 2) BigDecimal price,
                LocalDate shipped,
                JsonNode raw,
                @Range(minimum = "0", maximum = "100") int percentage,
                @Items(minItems = 1, uniqueItems = true) List<String> labels,
                @Reference UUID owner,
                @Owned Box box,
                @Default(value = "1", phase = Phase.DECODE) int version,
                Size size
            ) {}

            @ValueObject
            record Box(String label) {}

            enum Size { SMALL, LARGE }
            """

        val KOTLIN_SHIPMENT =
            """
            /**
             * A shipment.
             *
             * @property id the identity
             * @property code the code
             */
            @Entity(aggregateRoot = true, invariant = "checkShipment")
            data class Shipment(
                @Identity val id: UUID,
                @Length(minLength = 1, maxLength = 8) @Pattern("^[A-Z]+") val code: String,
                val count: Int,
                val total: Long,
                val small: Short,
                val ratio: Double,
                val rate: Float,
                val active: Boolean,
                val boxed: Int,
                val note: String?,
                val tags: List<String?>,
                val numbers: Set<Long>,
                val counts: Map<String, Int>,
                val attributes: Map<String, Any?>,
                val values: Map<String, Any>,
                val anything: Any,
                val data: ByteArray,
                @Decimal(10, 2) val price: BigDecimal,
                val shipped: LocalDate,
                val raw: JsonNode,
                @Range(minimum = "0", maximum = "100") val percentage: Int,
                @Items(minItems = 1, uniqueItems = true) val labels: List<String>,
                @Reference val owner: UUID,
                @Owned val box: Box,
                @Default("1", Phase.DECODE) val version: Int,
                val size: Size,
            )

            @ValueObject
            data class Box(val label: String)

            enum class Size { SMALL, LARGE }
            """
    }
}
