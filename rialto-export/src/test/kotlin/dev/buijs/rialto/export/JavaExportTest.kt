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

import dev.buijs.rialto.core.model.DefaultPhase
import dev.buijs.rialto.core.model.Property
import dev.buijs.rialto.core.model.Role
import dev.buijs.rialto.core.model.Shape
import dev.buijs.rialto.core.model.ShapeProperty
import dev.buijs.rialto.core.model.TypeDecl
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * Java records, enums and sealed interfaces annotated for export (docs/annotations.md): they export the contract the
 * same Kotlin would, and a finding about them names the forms of Java.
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

                @Value
                interface NoValue {}

                @Projection(source = Thing.class)
                class NoProjection {}

                @Shape(source = Thing.class)
                final class NoShape {}

                @Entity
                record Thing(@Identity UUID id) {}

                @Enum
                interface Plain {}

                @Value
                enum NotRecord { A }
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 NotRecord: @Value does not go on an enum class or a Java enum",
            "RIALTO-E003 @Entity on NoEntity needs to be a record: its components are the properties",
            "RIALTO-E003 @Value on NoValue needs to be a record: its components are the properties",
            "RIALTO-E003 @Projection on NoProjection needs to be a record: its components are the properties",
            "RIALTO-E003 @Enum on Plain needs an enum or a sealed interface of records",
            "RIALTO-E003 @Shape on NoShape needs to be a record: its components are the properties",
        )
        assertThat(javaTypes("@Value\nrecord Empty() {}")["Empty"]).isEqualTo(TypeDecl.Value(properties = emptyMap()))
    }

    @Test
    fun `a Java enum is a closed enum, and an extensible one needs the sealed form`() {
        // given
        val extensible = buildJava("@Enum(extensible = true)\nenum Open { A }").diagnostics.single()

        // when
        val types =
            javaTypes(
                """
                @Enum
                enum Color { RED, GREEN, BLUE; }

                enum Size { SMALL, LARGE }

                @Value
                record Shirt(Color color, Size size) {}
                """,
            )

        // then
        assertThat(types["Color"]).isEqualTo(TypeDecl.Enum(members = listOf("RED", "GREEN", "BLUE")))
        assertThat(types["Size"]).isEqualTo(TypeDecl.Enum(members = listOf("SMALL", "LARGE")))
        assertThat((types["Shirt"] as TypeDecl.Value).properties.mapValues { it.value.type })
            .containsExactlyEntriesOf(mapOf("color" to "Color", "size" to "Size"))
        assertThat("${extensible.id} ${extensible.message} | ${extensible.hint}").isEqualTo(
            "RIALTO-E003 @Enum(extensible = true) on enum Open: an enum cannot hold an unknown value | " +
                "Declare a sealed interface with a record per member and record Other(String wire) implements Open",
        )
    }

    @Test
    fun `an enum in the sealed form takes the wire value of each record, or its name`() {
        // when
        val types =
            javaTypes(
                """
                @Enum(extensible = true)
                sealed interface Priority {
                    record Standard() implements Priority {
                        public String wire() { return "standard"; }
                    }

                    record Express() implements Priority {
                        @Override
                        public String wire() {
                            return "express";
                        }
                    }

                    record LastMinute() implements Priority {}

                    record Other(String wire) implements Priority {}
                }

                @Enum(extensible = true)
                sealed interface Qualified {
                    record A() implements Qualified {}

                    record Other(java.lang.String wire) implements Qualified {}
                }
                """,
            )

        // then
        assertThat(types["Priority"])
            .isEqualTo(TypeDecl.Enum(members = listOf("standard", "express", "lastMinute"), extensible = true))
        assertThat(types["Qualified"]).isEqualTo(TypeDecl.Enum(members = listOf("a"), extensible = true))
    }

    @Test
    fun `an enum in the sealed form reports what it cannot read, in the forms of Java`() {
        // when
        val diagnostics = buildJava(SEALED_MISTAKES).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message}" }).containsExactlyElementsOf(SHOWN_SEALED_MISTAKES)
        assertThat(diagnostics.map { it.hint }.distinct()).contains(
            "An enum in the sealed form: record Standard() implements NoOther " +
                "{ public String wire() { return \"standard\"; } }, and record Other(String wire) implements NoOther",
            "An enum in the sealed form: record Standard() implements Closed " +
                "{ public String wire() { return \"standard\"; } }",
        )
    }

    @Test
    fun `a record with @Value(wraps = true) wraps its one scalar component`() {
        // when
        val types =
            javaTypes(
                """
                @Value(wraps = true)
                record Email(String value) {}

                @Value(wraps = true, invariant = "checkAmount")
                record Amount(@Decimal(precision = 10, scale = 2) BigDecimal value) {}

                @Value(wraps = false)
                record Named(String value) {}
                """,
            )

        // then
        assertThat(types["Email"]).isEqualTo(TypeDecl.Value(wraps = "string"))
        assertThat(types["Amount"]).isEqualTo(TypeDecl.Value(wraps = "decimal(10,2)", invariant = "checkAmount"))
        assertThat(types["Named"]).isEqualTo(TypeDecl.Value(properties = mapOf("value" to Property(type = "string"))))
    }

    @Test
    fun `@Value(wraps = true) on anything but one scalar component is reported`() {
        // expect
        assertThat(
            javaFindings(
                """
                @Value(wraps = true)
                record Two(String a, String b) {}

                @Value(wraps = true)
                record Known(Size size) {}

                @Value(wraps = true)
                record Listed(List<String> values) {}

                @Value(wraps = true)
                final class NoRecord {}

                @Value(wraps = true)
                record MaybeCount(@Nullable int value) {}

                @Union(discriminator = "kind")
                interface Open {}

                record A(String a) implements Open {}

                record B(String b) implements Open {}

                enum Size { SMALL }
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 @Value(wraps = true) on Two needs exactly one property, of a scalar",
            "RIALTO-E003 @Value(wraps = true) on Known needs exactly one property, of a scalar",
            "RIALTO-E003 @Value(wraps = true) on Listed needs exactly one property, of a scalar",
            "RIALTO-E003 @Value on NoRecord needs to be a record: its components are the properties",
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
                    @Value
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
    fun `a type is the class its name stands for, as javac finds it, a class of the package before a wildcard import`() {
        // expect
        assertThat(javaTypes("import java.time.*;\n\n@Value\nrecord Slot(Duration length, java.time.Instant at) {}"))
            .containsEntry(
                "Slot",
                TypeDecl.Value(
                    properties =
                        mapOf(
                            "length" to Property(type = "duration"),
                            "at" to Property(type = "instant"),
                        ),
                ),
            )
        assertThat(
            javaFindings(
                "import java.time.*;\n\nrecord Duration(int days) {}\n\n@Value\nrecord Slot(Duration length) {}",
            ),
        ).containsExactly("RIALTO-E001 Slot.length: the type 'Duration' has no contract type")
        assertThat(javaTypes(STATIC_NESTED)).containsEntry(
            "Box",
            TypeDecl.Value(properties = mapOf("size" to Property(type = "Size"))),
        )
    }

    @Test
    fun `an import by name goes before a class of the package without a name, which no other package sees`() {
        // when
        val types = buildFiles(UNNAMED_PACKAGE).valueOrFail().types

        // then
        assertThat((types["Parcel"] as TypeDecl.Value).properties.mapValues { it.value.type })
            .containsExactlyEntriesOf(mapOf("pause" to "duration", "inner" to "Inner"))
        assertThat(buildFiles(UNNAMED_PACKAGE_UNSEEN).diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-E001 Order.marker: the type 'Marker' has no contract type",
            "RIALTO-E001 Order.inner: the type 'Outer.Inner' has no contract type",
        )
    }

    @Test
    fun `an Optional or a nullable primitive has no contract type, with a hint for what does`() {
        // when
        val diagnostics =
            buildJava("@Value\nrecord Wrong(java.util.Optional<String> maybe, @Nullable int count) {}").diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message} | ${it.hint}" }).containsExactly(
            "RIALTO-E001 Wrong.maybe: the type 'java.util.Optional<String>' has no contract type | " +
                "A value that may be absent has @Nullable, such as @Nullable String",
            "RIALTO-E001 Wrong.count: the primitive 'int' cannot be null | " +
                "Use its wrapper type, such as Integer for int, for a property that may be absent",
        )
    }

    @Test
    fun `an argument may be a constant of a class or an interface, also by a static import, and members one string`() {
        // when
        val properties =
            (
                javaTypes(
                    """
                    import static example.More.MAX;

                    interface Limits {
                        int CODE = 3;
                        String PREFIX = "x-";
                    }

                    final class More {
                        static final int MAX = Limits.CODE * 2;

                        private More() {}
                    }

                    @Value
                    record Rule(
                        @Length(max = MAX) String a,
                        @Length(max = Limits.CODE) String b,
                        @Pattern(regex = 1 + Limits.PREFIX) String c,
                        @RequiredWhen(property = "a", members = "x") @Nullable String d,
                        @AbsentWhen(property = "a", members = {"y", "z"}) @Nullable String e
                    ) {}
                    """,
                )["Rule"] as TypeDecl.Value
            ).properties

        // then
        assertThat(properties).containsExactlyEntriesOf(
            mapOf(
                "a" to Property(type = "string", maxLength = 6),
                "b" to Property(type = "string", maxLength = 3),
                "c" to Property(type = "string", pattern = "1x-"),
                "d" to Property(type = "string", nullable = true, requiredWhen = mapOf("a" to listOf("x"))),
                "e" to Property(type = "string", nullable = true, absentWhen = mapOf("a" to listOf("y", "z"))),
            ),
        )
    }

    @Test
    fun `an int argument takes a byte, short or char, as javac converts it, and no long`() {
        // when
        val properties = (javaTypes(SIZED)["Sized"] as TypeDecl.Value).properties

        // then
        assertThat(properties.mapValues { it.value.maxLength ?: it.value.type }).containsExactlyEntriesOf(
            mapOf("a" to 10, "b" to 20, "c" to 65, "d" to 66, "e" to "decimal(10,2)"),
        )
        assertThat(javaFindings("@Value\nrecord Bad(@Decimal(precision = 10L, scale = 2) BigDecimal e) {}"))
            .containsExactly("RIALTO-E003 Bad.e: @Decimal(precision = 10L) is not an int")
    }

    @Test
    fun `a union takes its records as variants, and reports a variant that is no record`() {
        // given
        val valid =
            """
            @Union(discriminator = "kind")
            sealed interface Figure permits Circle, Square, Dot {}

            record Circle(int radius) implements Figure {}

            @Variant("box")
            record Square(int side) implements Figure {}

            record Dot() implements Figure {}
            """

        // when
        val types = javaTypes(valid)

        // then
        assertThat(types["Figure"])
            .isEqualTo(TypeDecl.Union("kind", mapOf("circle" to "Circle", "box" to "Square", "dot" to "Dot")))
        assertThat(types["Dot"]).isEqualTo(TypeDecl.Value(properties = emptyMap()))
        assertThat(
            javaFindings(
                """
                @Union(discriminator = "kind")
                sealed interface Animal {}

                final class Cat implements Animal {}

                record Dog(String name) implements Animal {}
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 Cat, a variant of Animal, needs to be a record: its components are the properties",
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
                record Summary(@From(path = "name") String title, int size) {}

                @Shape(source = Thing.class, partial = true)
                record CreateThing(@Role(value = RoleKind.APPLICATION, provider = "newId") UUID id, @Length(max = 5) String name) {}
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
                        "id" to ShapeProperty(role = Role.APPLICATION, provider = "newId"),
                        "name" to ShapeProperty(role = Role.CALLER, maxLength = 5),
                    ),
            ),
        )
    }

    @Test
    fun `an annotation is checked against its declaration, as javac checks it`() {
        // expect
        assertThat(
            javaFindings(
                """
                @Value
                record Checked(
                    @Pattern("^[A-Z]+$") String a,
                    @Length(maximum = 80) String b,
                    @Format(name = "") String c
                ) {}
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 Checked.a: @Pattern has no argument value",
            "RIALTO-E003 Checked.a: @Pattern needs the argument regex",
            "RIALTO-E003 Checked.b: @Length has no argument maximum",
            "RIALTO-E003 Checked.c: @Format(name = \"\") is empty",
        )
    }

    @Test
    fun `a record and a Kotlin class of one name are reported, as are two values of one discriminator`() {
        // expect
        assertThat(
            buildJava(
                java =
                    """
                    @Value
                    record Address(String street) {}

                    @Union(discriminator = "method")
                    sealed interface Payment permits Card, CreditCard {}

                    record Card(String number) implements Payment {}

                    @Variant("card")
                    record CreditCard(String number) implements Payment {}
                    """,
                kotlin = "@Value\ndata class Address(val city: String)",
            ).diagnostics.map { "${it.id} ${it.location} ${it.message}" },
        ).containsExactly(
            "RIALTO-E002 Types.java:15:1 'Address' is exported as a type by two classes, here and at Other.kt:15:1",
            "RIALTO-E003 Types.java:18:1 Payment: Card and CreditCard have the same discriminator value 'card'",
        )
    }

    @Test
    fun `a Java source that does not read is reported at its line, with a hint in the words of Java`() {
        // when
        val finding = buildJava("@Value\nrecord Broken(String a String b) {}").diagnostics.single()

        // then
        assertThat("${finding.id} ${finding.location.line} ${finding.message} | ${finding.hint}").isEqualTo(
            "RIALTO-E005 15 Broken: ')' expected, but found 'String' | " +
                "Write it as the Java of docs/annotations.md: every form there is read",
        )
    }

    @Test
    fun `a Java class may name a Kotlin class, and the other way around`() {
        // when
        val types =
            buildJava(
                java =
                    """
                    @Entity
                    record Order(@Identity UUID id, Code code, Level level, @Length(max = Limits.CODE) String note) {}
                    """,
                kotlin =
                    """
                    @Value
                    value class Code(val v: String)

                    enum class Level { LOW, HIGH }

                    object Limits {
                        const val CODE = 4
                    }

                    @Value
                    data class Note(val order: Order)
                    """,
            ).valueOrFail().types

        // then
        assertThat((types["Order"] as TypeDecl.Entity).properties.mapValues { it.value.type }).containsExactlyEntriesOf(
            mapOf("id" to "uuid", "code" to "Code", "level" to "Level", "note" to "string"),
        )
        assertThat((types["Order"] as TypeDecl.Entity).properties.getValue("note").maxLength).isEqualTo(4)
        assertThat(types["Code"]).isEqualTo(TypeDecl.Value(wraps = "string"))
        assertThat(types["Level"]).isEqualTo(TypeDecl.Enum(members = listOf("LOW", "HIGH")))
        assertThat(types["Note"]).isEqualTo(TypeDecl.Value(properties = mapOf("order" to Property(type = "Order"))))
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
    fun `@Enum through the wildcard import alone is ambiguous with java lang Enum`() {
        // when
        val diagnostic = buildFiles(mapOf("Types.java" to AMBIGUOUS_ENUM)).diagnostics.single()

        // then
        assertThat("${diagnostic.id} ${diagnostic.location} ${diagnostic.message}").isEqualTo(
            "RIALTO-E003 Types.java:6:1 Size: @Enum is ambiguous with java.lang.Enum, as both are imported with *",
        )
        assertThat(diagnostic.hint).isEqualTo("Import dev.buijs.rialto.annotations.Enum by its name")
    }

    @Test
    fun `a class of java lang that is not public hides no class imported with a wildcard`() {
        // when
        val types = buildFiles(NOT_PUBLIC).valueOrFail().types

        // then
        assertThat(
            types["Plan"],
        ).isEqualTo(TypeDecl.Value(properties = mapOf("shutdown" to Property(type = "Shutdown"))))
    }

    @Test
    fun `an array as a type has a hint for the list to declare`() {
        // when
        val diagnostics = buildJava("@Value\nrecord Order(String[] names, int[] counts, String... rest) {}").diagnostics

        // then
        assertThat(diagnostics.map { "${it.message} | ${it.hint}" }).containsExactly(
            "Order.names: the type 'String[]' has no contract type | An array has no contract type: use a List<String>",
            "Order.counts: the type 'int[]' has no contract type | " +
                "An array has no contract type: use a List of its wrapper type, such as List<Integer>",
            "Order.rest: the type 'String[]' has no contract type | An array has no contract type: use a List<String>",
        )
    }

    @Test
    fun `an enum argument is an entry of its enum of Rialto, which only a static import brings by its own name`() {
        // when
        val types = buildFiles(ENUM_ARGUMENTS).valueOrFail().types
        val findings = buildFiles(mapOf("shop/Plain.java" to NO_ENUM_ARGUMENT)).diagnostics.map { it.message }

        // then
        assertThat(types.mapValues { (_, type) -> phases(type) }).containsExactlyInAnyOrderEntriesOf(
            mapOf(
                "Star" to listOf(DefaultPhase.DECODE, DefaultPhase.BUSINESS),
                "Static" to listOf(DefaultPhase.DECODE),
                "All" to listOf(DefaultPhase.STORAGE),
                "Module" to listOf(DefaultPhase.BUSINESS),
            ),
        )
        assertThat(findings).containsExactly(
            "Plain.a: @Default needs a value in JSON and a phase: Phase.DECODE, Phase.BUSINESS or Phase.STORAGE",
        )
    }

    @Test
    fun `an annotation is a class nested where it is written before it is Rialto's, as javac finds it`() {
        // when
        val types = buildFiles(NESTED_ANNOTATIONS).valueOrFail().types
        val findings = buildFiles(AMBIGUOUS_ANNOTATIONS).diagnostics.map { "${it.id} ${it.message} | ${it.hint}" }

        // then
        assertThat(types).containsExactlyEntriesOf(
            mapOf("Own" to TypeDecl.Value(properties = mapOf("text" to Property(type = "string")))),
        )
        assertThat(findings).containsExactly(
            "RIALTO-E003 Line.text: @Length is ambiguous with other.Holder.Length, as both are imported with * | " +
                "Import dev.buijs.rialto.annotations.Length by its name",
            "RIALTO-E003 Row: @Value is ambiguous with other.Value, as both are imported with * | " +
                "Import dev.buijs.rialto.annotations.Value by its name",
        )
    }

    @Test
    fun `import module brings the annotations after every import with a wildcard, and another module may as well`() {
        // when
        val types = buildFiles(MODULES).valueOrFail().types
        val findings = buildFiles(MODULE_CONFLICTS).diagnostics.map { "${it.id} ${it.message}" }

        // then
        assertThat(types.mapValues { (_, type) -> (type as TypeDecl.Value).properties["a"] }).containsExactlyEntriesOf(
            mapOf(
                "A" to Property(type = "string", maxLength = 3),
                "D" to Property(type = "string"),
                "F" to Property(type = "string"),
                "G" to Property(type = "string", maxLength = 1),
                "S" to Property(type = "string"),
            ),
        )
        assertThat((types["F"] as TypeDecl.Value).properties["id"]).isEqualTo(Property(type = "uuid"))
        assertThat(findings).containsExactly(
            "RIALTO-E003 B: @Enum is java.lang.Enum, which goes before an import module",
            "RIALTO-E003 C.a: @Pattern is ambiguous with java.util.regex.Pattern, which import module java.base " +
                "brings as well",
            "RIALTO-E003 E: @Value is perhaps a class of the module com.acme.lib as well, which the export cannot tell",
            "RIALTO-E003 H.a: @Range is ambiguous with org.w3c.dom.ranges.Range, which import module java.se brings " +
                "as well",
            "RIALTO-E003 S.a: @Length is perhaps a class of q.Holder.*, which goes before an import module and which " +
                "the export cannot tell",
        )
    }

    @Test
    fun `import module brings the classes of the JDK, after every import with a wildcard`() {
        // when
        val types = buildFiles(mapOf("p/T.java" to MODULE_TYPES)).valueOrFail().types
        val findings = buildFiles(MODULE_TYPE_FINDINGS).diagnostics.map { "${it.id} ${it.message}" }

        // then
        assertThat(types["T"]).isEqualTo(
            TypeDecl.Value(
                properties =
                    mapOf(
                        "id" to Property(type = "uuid"),
                        "tags" to Property(type = "list<string>"),
                        "on" to Property(type = "date"),
                    ),
            ),
        )
        assertThat(findings).containsExactly(
            "RIALTO-E001 U.on: the type 'Date' has no contract type",
            "RIALTO-E001 V.tags: the type 'List' has no contract type",
            "RIALTO-E001 W.id: the type 'UUID' has no contract type",
            "RIALTO-E001 X.id: the type 'UUID' has no contract type",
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

                @Value
                record Place(String city) {}

                @Projection(source = Order.class)
                record OrderView(UUID id, @From(path = "destination.city") String city) {}

                @Value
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
                @Value(wraps = true)
                record Email(@Length(max = 3) String value) {}

                @Value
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
        /** `int` arguments of a `byte`, a `short` and a `char`; javac 25 compiles it. */
        val SIZED =
            """
            final class Small {
                static final byte B = 10;
                static final short S = 20;
                static final char C = 'A';

                private Small() {}
            }

            @Value
            record Sized(
                @Length(max = Small.B) String a,
                @Length(max = Small.S) String b,
                @Length(max = 'A') String c,
                @Length(max = Small.C + 1) String d,
                @Decimal(precision = Small.B, scale = 2) BigDecimal e
            ) {}
            """

        /**
         * Rialto's module imported, with `java.util.regex.*` and `q.*`, a package of the sources, which bring a class of
         * the name of an annotation before it, but not `UUID` before `java.base`, as does `q.Holder.*`, a class of the
         * sources; javac 25 compiles A, F, G and S, and refuses `Pattern` of D.
         */
        val MODULES =
            mapOf(
                "p/A.java" to "package p;\n\n$MODULE\n@Value\npublic record A(@Length(max = 3) String a) {}\n",
                "p/D.java" to
                    "package p;\n\n${MODULE}import java.util.regex.*;\n\n" +
                    "@Value\nrecord D(@Pattern(regex = \"x\") String a) {}\n",
                "p/F.java" to
                    "package p;\n\n${MODULE}import module java.base;\nimport q.*;\n\n" +
                    "@Value\nrecord F(@Length(max = 3) String a, UUID id) {}\n",
                "p/G.java" to
                    "package p;\n\n${MODULE}import module java.se;\n\n@Value\nrecord G(@Length(max = 1) String a) {}\n",
                "p/S.java" to
                    "package p;\n\nimport dev.buijs.rialto.annotations.Value;\n${MODULE}import static q.Holder.*;\n\n" +
                    "@Value\nrecord S(@Length(max = 3) String a) {}\n",
                "q/Length.java" to "package q;\n\npublic @interface Length {\n    int max();\n}\n",
                "q/Holder.java" to
                    "package q;\n\npublic class Holder {\n    public @interface Length {\n        int max();\n    }\n}\n",
            )

        /**
         * Rialto's module beside `java.lang`, which goes first, beside modules of the JDK that bring a class of the same
         * name, which javac 25 refuses as ambiguous, and beside a module and a static import with `*` the export cannot
         * see into, as `q.Holder` is no class of the sources here.
         */
        val MODULE_CONFLICTS =
            mapOf(
                "p/B.java" to "package p;\n\n$MODULE\n@Enum\nenum B { X }\n",
                "p/C.java" to
                    "package p;\n\n${MODULE}import module java.base;\n\n" +
                    "@Value\nrecord C(@Pattern(regex = \"x\") String a, @Length(max = 1) String b) {}\n",
                "p/E.java" to "package p;\n\n${MODULE}import module com.acme.lib;\n\n@Value\nrecord E(String a) {}\n",
                "p/H.java" to
                    "package p;\n\n${MODULE}import module java.se;\n\n@Value\nrecord H(@Range(min = \"1\") int a) {}\n",
                "p/S.java" to
                    "package p;\n\nimport dev.buijs.rialto.annotations.Value;\n${MODULE}import static q.Holder.*;\n\n" +
                    "@Value\nrecord S(@Length(max = 3) String a) {}\n",
            )

        const val MODULE = "import module dev.buijs.rialto.annotations;\n"

        /** `UUID`, `List` and `LocalDate` of `java.base`, which javac 25 compiles. */
        const val MODULE_TYPES =
            "package p;\n\n${MODULE}import module java.base;\n\n" +
                "@Value\nrecord T(UUID id, List<String> tags, LocalDate on) {}\n"

        /**
         * `Date`, which `java.se` brings twice and javac 25 refuses as ambiguous; `List`, which `java.awt.*` brings
         * before `java.base` does; `UUID`, which a module the export cannot see into may bring as well, or a static
         * import with `*` before `java.base`.
         */
        val MODULE_TYPE_FINDINGS =
            mapOf(
                "p/U.java" to "package p;\n\n${MODULE}import module java.se;\n\n@Value\nrecord U(Date on) {}\n",
                "p/V.java" to
                    "package p;\n\n${MODULE}import module java.base;\nimport java.awt.*;\n\n" +
                    "@Value\nrecord V(List tags) {}\n",
                "p/W.java" to
                    "package p;\n\nimport dev.buijs.rialto.annotations.Value;\nimport module java.base;\n" +
                    "import module com.acme.lib;\n\n@Value\nrecord W(UUID id) {}\n",
                "p/X.java" to
                    "package p;\n\nimport dev.buijs.rialto.annotations.Value;\nimport module java.base;\n" +
                    "import static q.Holder.*;\n\n@Value\nrecord X(UUID id) {}\n",
            )

        /** `other.Shutdown` through `import other.*`, which the package-private `java.lang.Shutdown` leaves; javac 25. */
        val NOT_PUBLIC =
            mapOf(
                "other/Shutdown.java" to
                    "package other;\n\nimport dev.buijs.rialto.annotations.*;\n\n@Value\npublic record Shutdown(int at) {}\n",
                "example/Plan.java" to
                    "package example;\n\nimport dev.buijs.rialto.annotations.*;\nimport other.*;\n\n" +
                    "@Value\nrecord Plan(Shutdown shutdown) {}\n",
            )

        /** `@Enum` with only the wildcard import, which javac 25 refuses: "reference to Enum is ambiguous". */
        const val AMBIGUOUS_ENUM =
            "package example;\n\nimport dev.buijs.rialto.annotations.*;\n\n@Enum\nenum Size { S }\n"

        /** A nested class brought by a static import, which javac finds before the classes of the package. */
        val STATIC_NESTED =
            """
            import static example.Codes.Size;

            @Value
            record Box(Size size) {}

            class Codes { enum Size { S } }
            """.trimIndent()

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
                @Length(min = 1, max = 8) @Pattern(regex = "^[A-Z]+") String code,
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
                @Range(min = "0", max = "100") int percentage,
                @Items(min = 1, unique = true) List<String> labels,
                @Reference UUID owner,
                @Owned Box box,
                @Default(value = "1", phase = Phase.DECODE) int version,
                Size size
            ) {}

            @Value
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
                @Length(min = 1, max = 8) @Pattern("^[A-Z]+") val code: String,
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
                @Range(min = "0", max = "100") val percentage: Int,
                @Items(min = 1, unique = true) val labels: List<String>,
                @Reference val owner: UUID,
                @Owned val box: Box,
                @Default("1", Phase.DECODE) val version: Int,
                val size: Size,
            )

            @Value
            data class Box(val label: String)

            enum class Size { SMALL, LARGE }
            """

        /**
         * Annotations `Value` and `Length` nested in the sources, which go before those of Rialto where a record is
         * in the body that nests or inherits them, also from an interface and before an import by name; an annotation
         * on a record is outside its own body, so only `Own` is a value. Verified with javac 25.
         */
        val NESTED_ANNOTATIONS =
            mapOf(
                "shop/Persistence.java" to
                    """
                    package shop;

                    import dev.buijs.rialto.annotations.*;

                    public class Persistence {
                        @interface Value {}

                        @Value
                        record Row(int x) {}
                    }
                    """.trimIndent(),
                "shop/Implements.java" to
                    """
                    package shop;

                    import dev.buijs.rialto.annotations.*;

                    interface Marks {
                        @interface Value {}
                    }

                    public class Implements implements Marks {
                        @Value
                        record Inherited(int x) {}
                    }
                    """.trimIndent(),
                "shop/Named.java" to
                    """
                    package shop;

                    import dev.buijs.rialto.annotations.Value;

                    public class Named {
                        @interface Value {}

                        @Value
                        record Hidden(int x) {}
                    }
                    """.trimIndent(),
                "shop/Own.java" to
                    """
                    package shop;

                    import dev.buijs.rialto.annotations.*;

                    @Value
                    public record Own(@Length(max = 3) String text) {
                        @interface Value {}

                        @interface Length {
                            int max();
                        }
                    }
                    """.trimIndent(),
            )

        /**
         * `Value` of `other.*` and `Length` of `other.Holder.*` beside those of Rialto, which javac 25 refuses:
         * "reference to Value is ambiguous".
         */
        val AMBIGUOUS_ANNOTATIONS =
            mapOf(
                "other/Value.java" to "package other;\n\npublic @interface Value {}\n",
                "other/Holder.java" to
                    "package other;\n\npublic class Holder {\n    public @interface Length {\n        int max();\n    }\n}\n",
                "shop/Row.java" to "package shop;\n\n${RIALTO}import other.*;\n\n@Value\nrecord Row(int x) {}\n",
                "shop/Line.java" to
                    "package shop;\n\nimport dev.buijs.rialto.annotations.Value;\n" +
                    "import dev.buijs.rialto.annotations.*;\nimport static other.Holder.*;\n\n" +
                    "@Value\nrecord Line(@Length(max = 3) String text) {}\n",
            )

        /**
         * A phase by the name of its enum, imported with `*` or with the module, or written with its package, and by
         * its own name through a static import; javac 25 compiles each.
         */
        val ENUM_ARGUMENTS =
            mapOf(
                "shop/Star.java" to
                    """
                    package shop;

                    import dev.buijs.rialto.annotations.*;

                    @Value
                    public record Star(
                        @Default(value = "1", phase = Phase.DECODE) int a,
                        @Default(value = "2", phase = dev.buijs.rialto.annotations.Phase.BUSINESS) int b
                    ) {}
                    """.trimIndent(),
                "shop/Static.java" to
                    """
                    package shop;

                    import dev.buijs.rialto.annotations.Default;
                    import dev.buijs.rialto.annotations.Value;
                    import static dev.buijs.rialto.annotations.Phase.DECODE;

                    @Value
                    public record Static(@Default(value = "1", phase = DECODE) int a) {}
                    """.trimIndent(),
                "shop/All.java" to
                    """
                    package shop;

                    import dev.buijs.rialto.annotations.*;
                    import static dev.buijs.rialto.annotations.Phase.*;

                    @Value
                    public record All(@Default(value = "1", phase = STORAGE) int a) {}
                    """.trimIndent(),
                "shop/Module.java" to
                    """
                    package shop;

                    import module dev.buijs.rialto.annotations;

                    @Value
                    public record Module(@Default(value = "1", phase = Phase.BUSINESS) int a) {}
                    """.trimIndent(),
            )

        /** An import without `static` of all of `Phase`, which brings no entry: javac 25 cannot find `STORAGE`. */
        val NO_ENUM_ARGUMENT =
            """
            package shop;

            import dev.buijs.rialto.annotations.*;
            import dev.buijs.rialto.annotations.Phase.*;

            @Value
            public record Plain(@Default(value = "1", phase = STORAGE) int a) {}
            """.trimIndent()

        /** The import of the annotations in a file that is given whole. */
        const val RIALTO = "import dev.buijs.rialto.annotations.*;\n\n"

        /** A class `Outer` of the package without a name, with a record nested in it. */
        const val OUTER = RIALTO + "public class Outer {\n    @Value\n    public record Inner(String x) {}\n}\n"

        /**
         * A record `Duration` and a class `Outer` of the package without a name, where an import by name goes before
         * the first; javac 25 compiles it.
         */
        val UNNAMED_PACKAGE =
            mapOf(
                "Duration.java" to RIALTO + "@Value\npublic record Duration(long seconds) {}\n",
                "Outer.java" to OUTER,
                "Parcel.java" to
                    "import dev.buijs.rialto.annotations.*;\nimport java.time.Duration;\n\n" +
                    "@Value\npublic record Parcel(Duration pause, Outer.Inner inner) {}\n",
            )

        /** The classes of the package without a name, named in another package, which javac 25 refuses. */
        val UNNAMED_PACKAGE_UNSEEN =
            mapOf(
                "Marker.java" to RIALTO + "@Value\npublic record Marker(String x) {}\n",
                "Outer.java" to OUTER,
                "shop/Order.java" to
                    "package shop;\n\n" + RIALTO + "@Value\npublic record Order(Marker marker, Outer.Inner inner) {}\n",
            )

        val SEALED_MISTAKES =
            """
            @Enum(extensible = true)
            sealed interface NoOther {
                record A() implements NoOther {}
            }

            @Enum(extensible = true)
            sealed interface TwoOthers {
                record A() implements TwoOthers {}
                record Other(String wire) implements TwoOthers {}
                record Another(String wire) implements TwoOthers {}
            }

            @Enum(extensible = true)
            sealed interface Misnamed {
                record A() implements Misnamed {}
                record Unknown(String wire, int extra) implements Misnamed {}
            }

            @Enum
            sealed interface Closed {
                record A() implements Closed {}
                record Other(String wire) implements Closed {}
            }

            @Enum
            sealed interface Empty {}

            @Enum
            sealed interface Computed {
                record A() implements Computed { public String wire() { return name(); } }
                record B() implements Computed { public String wire() { return "same"; } }
                record C() implements Computed { public String wire() { return "same"; } }
                record D() implements Computed { public String wire() { String w = "d"; return w; } }
                final class Nested implements Computed {}
                record Helpers() {}
            }

            @Enum
            sealed interface Scattered {
                record A() implements Scattered {}
            }

            record Outside() implements Scattered {}
            """

        val SHOWN_SEALED_MISTAKES =
            listOf(
                "RIALTO-E003 @Enum(extensible = true) on NoOther needs record Other(String wire) for an unknown value",
                "RIALTO-E003 TwoOthers: exactly one record with components, Other, holds an unknown value",
                "RIALTO-E003 Misnamed.Unknown: the record with components for an unknown value is named Other",
                "RIALTO-E003 Misnamed.Unknown: needs exactly one component, String wire",
                "RIALTO-E003 Closed.Other: a record with components holds an unknown value, which only " +
                    "@Enum(extensible = true) allows",
                "RIALTO-E003 @Enum on Empty needs at least one record member",
                "RIALTO-E003 Computed.Nested: only records that implement Computed belong in the body of an enum",
                "RIALTO-E003 Computed.Helpers: only records that implement Computed belong in the body of an enum",
                "RIALTO-E003 Computed.A: wire is not a string literal",
                "RIALTO-E003 Computed.D: wire is not a string literal",
                "RIALTO-E003 Computed: B and C have the same wire value 'same'",
                "RIALTO-E003 Outside implements Scattered outside its body; nest the members in it",
            )
    }
}
