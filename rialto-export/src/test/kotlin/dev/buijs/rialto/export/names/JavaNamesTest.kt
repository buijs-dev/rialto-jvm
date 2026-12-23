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

package dev.buijs.rialto.export.names

import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.export.ExportTestBase
import dev.buijs.rialto.export.valueOrFail
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** Tests that a name in Java stands for the class or annotation javac finds for it, also through `import module`. */
class JavaNamesTest : ExportTestBase() {
    @Test
    fun `a type is the class its name stands for, as javac finds it, a class of the package before a wildcard import`() {
        // expect
        assertThat(
            javaTypes("import java.time.*;\n\n@ValueObject\nrecord Slot(Duration length, java.time.Instant at) {}"),
        ).containsEntry(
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
                "import java.time.*;\n\nrecord Duration(int days) {}\n\n@ValueObject\nrecord Slot(Duration length) {}",
            ),
        ).containsExactly("RIALTO-E001 Slot.length: the type 'Duration' has no contract type")
        assertThat(javaTypes(STATIC_NESTED)).containsEntry(
            "Box",
            TypeDecl.Value(properties = mapOf("size" to Property(type = "Size"))),
        )
    }

    @Test
    fun `in Java a nested class is also found through a class that inherits it, as javac finds Sub_Nested`() {
        // when
        val types =
            javaTypes(
                """
                @ValueObject
                record Holder(Sub.Nested nested, Sub.Deep deep) {}

                class Base {
                    @ValueObject
                    record Nested(String code) {}
                }

                interface Shared {
                    @ValueObject
                    record Deep(String code) {}
                }

                class Sub extends Base implements Shared {}
                """,
            )

        // then
        assertThat((types["Holder"] as TypeDecl.Value).properties.mapValues { it.value.type })
            .containsExactlyEntriesOf(mapOf("nested" to "Nested", "deep" to "Deep"))
        assertThat(
            buildJava("@ValueObject\nrecord Lost(Sub.Missing missing) {}\nclass Base {}\nclass Sub extends Base {}")
                .diagnostics
                .map { "${it.id} ${it.message}" },
        ).containsExactly("RIALTO-E001 Lost.missing: the type 'Sub.Missing' has no contract type")
    }

    @Test
    fun `in Java a nested class that is private is not inherited, as javac passes over it`() {
        // when
        val types =
            javaTypes(
                """
                enum Size { PACKAGE }

                class Base {
                    private enum Size { HIDDEN }
                }

                class Hides extends Base {
                    @ValueObject
                    record Box(Size size) {}
                }
                """,
            )

        // then
        assertThat(types["Size"]).isEqualTo(TypeDecl.Enum(members = listOf("PACKAGE")))
    }

    @Test
    fun `in Java a qualified name passes over a private class of a superclass, as javac does`() {
        // when
        val types =
            javaTypes(
                """
                class Base {
                    private enum Size { HIDDEN }
                }

                interface Sized {
                    enum Size { INHERITED }
                }

                class Sub extends Base implements Sized {}

                @ValueObject
                record Box(Sub.Size size) {}
                """,
            )

        // then
        assertThat(types["Size"]).isEqualTo(TypeDecl.Enum(members = listOf("INHERITED")))
    }

    @Test
    fun `Java sees a private class of Kotlin in its own package, as its class file is package private`() {
        // when
        val outcome =
            buildJava(
                java = "@ValueObject\nrecord Box(Size size) {}",
                kotlin = "private enum class Size { SMALL }",
            )

        // then
        assertThat(outcome.valueOrFail().types["Size"]).isEqualTo(TypeDecl.Enum(members = listOf("SMALL")))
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
    fun `a Java class may name a Kotlin class, and the other way around`() {
        // when
        val types =
            buildJava(
                java =
                    """
                    @Entity
                    record Order(@Identity UUID id, Code code, Level level, @Length(maxLength = Limits.CODE) String note) {}
                    """,
                kotlin =
                    """
                    @ValueObject
                    value class Code(val v: String)

                    enum class Level { LOW, HIGH }

                    object Limits {
                        const val CODE = 4
                    }

                    @ValueObject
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
    fun `a class of java lang that is not public hides no class imported with a wildcard`() {
        // when
        val types = buildFiles(NOT_PUBLIC).valueOrFail().types

        // then
        assertThat(
            types["Plan"],
        ).isEqualTo(TypeDecl.Value(properties = mapOf("shutdown" to Property(type = "Shutdown"))))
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
            "RIALTO-E003 Row: @ValueObject is ambiguous with other.ValueObject, as both are imported with * | " +
                "Import dev.buijs.rialto.annotations.ValueObject by its name",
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
            "RIALTO-E003 C.a: @Pattern is ambiguous with java.util.regex.Pattern, which import module java.base " +
                "brings as well",
            "RIALTO-E003 E: @ValueObject is perhaps a class of the module com.acme.lib as well, which the export cannot tell",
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

    private companion object {
        /**
         * Files that import Rialto's module next to other imports. javac 25 compiles A, F, G and S, and refuses D.
         *
         * Three imports bring a class with the name of an annotation, and each goes before the module of Rialto:
         *
         * - `java.util.regex.*` brings `Pattern`, so the `Pattern` of D is `java.util.regex.Pattern`.
         * - `q.*` brings `Length` from a package of the sources.
         * - The static import `q.Holder.*` brings `Length` from a class of the sources.
         *
         * `q.*` brings no `UUID`, so the `UUID` of F comes from `import module java.base`.
         */
        val MODULES =
            mapOf(
                "p/A.java" to
                    "package p;\n\n$MODULE\n@ValueObject\npublic record A(@Length(maxLength = 3) String a) {}\n",
                "p/D.java" to
                    "package p;\n\n${MODULE}import java.util.regex.*;\n\n" +
                    "@ValueObject\nrecord D(@Pattern(\"x\") String a) {}\n",
                "p/F.java" to
                    "package p;\n\n${MODULE}import module java.base;\nimport q.*;\n\n" +
                    "@ValueObject\nrecord F(@Length(maxLength = 3) String a, UUID id) {}\n",
                "p/G.java" to
                    "package p;\n\n${MODULE}import module java.se;\n\n@ValueObject\nrecord G(@Length(maxLength = 1) String a) {}\n",
                "p/S.java" to
                    "package p;\n\nimport dev.buijs.rialto.annotations.ValueObject;\n${MODULE}import static " +
                    "q.Holder.*;\n\n" +
                    "@ValueObject\nrecord S(@Length(maxLength = 3) String a) {}\n",
                "q/Length.java" to "package q;\n\npublic @interface Length {\n    int maxLength();\n}\n",
                "q/Holder.java" to
                    "package q;\n\npublic class Holder {\n    public @interface Length {\n        int maxLength();\n    }\n}\n",
            )

        /**
         * Files that import Rialto's module beside imports that may bring a class of the same name.
         *
         * Some modules of the JDK do bring such a class, and javac 25 refuses those files as ambiguous.
         *
         * The export cannot see into the other imports. These are a module outside the JDK, and a static import with
         * `*` of `q.Holder`, which the sources do not declare here.
         */
        val MODULE_CONFLICTS =
            mapOf(
                "p/C.java" to
                    "package p;\n\n${MODULE}import module java.base;\n\n" +
                    "@ValueObject\nrecord C(@Pattern(\"x\") String a, @Length(maxLength = 1) String b) {}\n",
                "p/E.java" to
                    "package p;\n\n${MODULE}import module com.acme.lib;\n\n@ValueObject\nrecord E(String a) {}\n",
                "p/H.java" to
                    "package p;\n\n${MODULE}import module java.se;\n\n@ValueObject\nrecord H(@Range(minimum = \"1\") int a) {}\n",
                "p/S.java" to
                    "package p;\n\nimport dev.buijs.rialto.annotations.ValueObject;\n${MODULE}import static " +
                    "q.Holder.*;\n\n" +
                    "@ValueObject\nrecord S(@Length(maxLength = 3) String a) {}\n",
            )

        const val MODULE = "import module dev.buijs.rialto.annotations;\n"

        /** A record with `UUID`, `List` and `LocalDate` from `import module java.base`, which javac 25 compiles. */
        const val MODULE_TYPES =
            "package p;\n\n${MODULE}import module java.base;\n\n" +
                "@ValueObject\nrecord T(UUID id, List<String> tags, LocalDate on) {}\n"

        /**
         * Types for which the imports do not give a type of the contract.
         *
         * - `java.se` brings two classes `Date`, which javac 25 refuses as ambiguous.
         * - `java.awt.*` brings a `List`, which goes before the one of `java.base`.
         * - A module that the export cannot see into may also bring a `UUID`.
         * - A static import with `*` may bring a `UUID` too, which would go before the one of `java.base`.
         */
        val MODULE_TYPE_FINDINGS =
            mapOf(
                "p/U.java" to "package p;\n\n${MODULE}import module java.se;\n\n@ValueObject\nrecord U(Date on) {}\n",
                "p/V.java" to
                    "package p;\n\n${MODULE}import module java.base;\nimport java.awt.*;\n\n" +
                    "@ValueObject\nrecord V(List tags) {}\n",
                "p/W.java" to
                    "package p;\n\nimport dev.buijs.rialto.annotations.ValueObject;\nimport module java.base;\n" +
                    "import module com.acme.lib;\n\n@ValueObject\nrecord W(UUID id) {}\n",
                "p/X.java" to
                    "package p;\n\nimport dev.buijs.rialto.annotations.ValueObject;\nimport module java.base;\n" +
                    "import static q.Holder.*;\n\n@ValueObject\nrecord X(UUID id) {}\n",
            )

        /**
         * A record `other.Shutdown` that `import other.*` brings, which javac 25 compiles.
         *
         * `java.lang.Shutdown` does not hide the record. It is package-private, and `java.lang` only brings its public
         * classes.
         */
        val NOT_PUBLIC =
            mapOf(
                "other/Shutdown.java" to
                    "package other;\n\nimport dev.buijs.rialto.annotations.*;\n\n@ValueObject\npublic record Shutdown(int at) {}\n",
                "example/Plan.java" to
                    "package example;\n\nimport dev.buijs.rialto.annotations.*;\nimport other.*;\n\n" +
                    "@ValueObject\nrecord Plan(Shutdown shutdown) {}\n",
            )

        /** A nested class brought by a static import, which javac finds before the classes of the package. */
        val STATIC_NESTED =
            """
            import static example.Codes.Size;

            @ValueObject
            record Box(Size size) {}

            class Codes { enum Size { S } }
            """.trimIndent()

        /**
         * Annotations `ValueObject` and `Length` that are nested in classes of the sources, verified with javac 25.
         *
         * A nested annotation goes before Rialto's, even when Rialto's is imported by name. This applies to a record in
         * the body of a class that nests or inherits the annotation, also from an interface.
         *
         * Only `Own` is a Rialto value, because an annotation on a record is outside the body of that record. The
         * `@Length` on its component is the nested one, so `text` gets no maximum length.
         */
        val NESTED_ANNOTATIONS =
            mapOf(
                "shop/Persistence.java" to
                    """
                    package shop;

                    import dev.buijs.rialto.annotations.*;

                    public class Persistence {
                        @interface ValueObject {}

                        @ValueObject
                        record Row(int x) {}
                    }
                    """.trimIndent(),
                "shop/Implements.java" to
                    """
                    package shop;

                    import dev.buijs.rialto.annotations.*;

                    interface Marks {
                        @interface ValueObject {}
                    }

                    public class Implements implements Marks {
                        @ValueObject
                        record Inherited(int x) {}
                    }
                    """.trimIndent(),
                "shop/Named.java" to
                    """
                    package shop;

                    import dev.buijs.rialto.annotations.ValueObject;

                    public class Named {
                        @interface ValueObject {}

                        @ValueObject
                        record Hidden(int x) {}
                    }
                    """.trimIndent(),
                "shop/Own.java" to
                    """
                    package shop;

                    import dev.buijs.rialto.annotations.*;

                    @ValueObject
                    public record Own(@Length(maxLength = 3) String text) {
                        @interface ValueObject {}

                        @interface Length {
                            int maxLength();
                        }
                    }
                    """.trimIndent(),
            )

        /**
         * Annotations `ValueObject` of `other.*` and `Length` of `other.Holder.*` beside Rialto's, all imported with
         * `*`.
         *
         * javac 25 refuses them with the message "reference to ValueObject is ambiguous".
         */
        val AMBIGUOUS_ANNOTATIONS =
            mapOf(
                "other/ValueObject.java" to "package other;\n\npublic @interface ValueObject {}\n",
                "other/Holder.java" to
                    "package other;\n\npublic class Holder {\n    public @interface Length {\n        int maxLength();\n    }\n}\n",
                "shop/Row.java" to "package shop;\n\n${RIALTO}import other.*;\n\n@ValueObject\nrecord Row(int x) {}\n",
                "shop/Line.java" to
                    "package shop;\n\nimport dev.buijs.rialto.annotations.ValueObject;\n" +
                    "import dev.buijs.rialto.annotations.*;\nimport static other.Holder.*;\n\n" +
                    "@ValueObject\nrecord Line(@Length(maxLength = 3) String text) {}\n",
            )

        /** The wildcard import of the annotations, for a file that is given whole. */
        const val RIALTO = "import dev.buijs.rialto.annotations.*;\n\n"

        /** A class `Outer` in the unnamed package, with a record nested in it. */
        const val OUTER = RIALTO + "public class Outer {\n    @ValueObject\n    public record Inner(String x) {}\n}\n"

        /**
         * A record `Duration` and a class `Outer` in the unnamed package, used from that package. javac 25 compiles
         * them.
         *
         * The import by name of `java.time.Duration` goes before the record `Duration`.
         */
        val UNNAMED_PACKAGE =
            mapOf(
                "Duration.java" to RIALTO + "@ValueObject\npublic record Duration(long seconds) {}\n",
                "Outer.java" to OUTER,
                "Parcel.java" to
                    "import dev.buijs.rialto.annotations.*;\nimport java.time.Duration;\n\n" +
                    "@ValueObject\npublic record Parcel(Duration pause, Outer.Inner inner) {}\n",
            )

        /** Classes of the unnamed package, named from another package, which javac 25 refuses. */
        val UNNAMED_PACKAGE_UNSEEN =
            mapOf(
                "Marker.java" to RIALTO + "@ValueObject\npublic record Marker(String x) {}\n",
                "Outer.java" to OUTER,
                "shop/Order.java" to
                    "package shop;\n\n" + RIALTO +
                    "@ValueObject\npublic record Order(Marker marker, Outer.Inner inner) {}\n",
            )
    }
}
