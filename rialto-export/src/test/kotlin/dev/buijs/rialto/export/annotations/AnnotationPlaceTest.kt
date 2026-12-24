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

package dev.buijs.rialto.export.annotations

import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.export.ExportTestBase
import dev.buijs.rialto.export.valueOrFail
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import kotlin.io.path.readText

/**
 * Tests which annotation a name stands for, and where a Rialto annotation may be written.
 *
 * **Names.** A name stands for the annotation that Kotlin finds. A nested class, an import by name and a declaration of
 * the package all go before the wildcard import of the Rialto annotations.
 *
 * **Places.** A Rialto annotation in a place that does not take it is reported as `RIALTO-E003`.
 *
 * **Documentation.** The places are compared with the table "Where each annotation goes" of the docs, so that the two
 * stay equal.
 */
class AnnotationPlaceTest : ExportTestBase() {
    @Test
    fun `an annotation that a wildcard import does not bring from Rialto is another's`() {
        // when
        val outcome = build(FOREIGN)

        // then
        assertThat(outcome.diagnostics).isEmpty()
        assertThat(outcome.valueOrFail().types.keys).containsExactly("Id")
    }

    @Test
    fun `an annotation goes only where the contract holds it`() {
        // when
        val diagnostics = build(PLACES).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-E003 Mood: @Entity does not go on an enum class or a Java enum",
            "RIALTO-E003 Card: @Union does not go on a variant of a union",
            "RIALTO-E003 Gold: @Variant does not go on a member of an enum in the sealed form",
            "RIALTO-E003 Both: @Entity and @Shape exclude each other: a class exports one type or shape",
            "RIALTO-E003 Order.total: @Source does not go on a property of an entity",
            "RIALTO-E003 Line.id: @Identity does not go on a property of a value",
            "RIALTO-E003 Line.quantity: @Role does not go on a property of a value",
            "RIALTO-E003 Line.order: @Owned does not go on a property of a value",
            "RIALTO-E003 Line.code: @Decimal is for a BigDecimal, not for 'String'",
            "RIALTO-E003 Line.amounts: @Decimal is for a BigDecimal, not for 'List<BigDecimal>'",
            "RIALTO-E003 Email.value: @Length does not go on the property of a wrapper",
            "RIALTO-E003 OrderView.id: @Length does not go on a property of a projection",
            "RIALTO-E003 OrderInput.total: @Default does not go on a property of a shape",
            "RIALTO-E003 Plain.a: @Length does not go on a parameter of another class",
            "RIALTO-E003 Plain.b: @Decimal does not go on a parameter of another class",
            "RIALTO-E003 Size.code: @Length does not go on a parameter of another class",
        )
        assertThat(diagnostics.mapNotNull { it.hint }.distinct()).containsExactly(
            "An enum class or a Java enum takes @Enumeration",
            "A variant of a union takes @Entity, @ValueObject and @Variant",
            "A member of an enum in the sealed form takes no annotation of Rialto",
            "A property of an entity takes " + PROPERTY.replace("@Reference", "@Identity, @Owned, @Reference"),
            "A property of a value takes $PROPERTY",
            "Declare it as a BigDecimal, or take @Decimal off",
            "The property of a wrapper takes @Decimal",
            "A property of a projection takes @Source",
            "A property of a shape takes @Role, @Length, @Range, @Items, @Pattern and @Format",
            "A parameter of another class takes no annotation of Rialto",
        )
    }

    @Test
    fun `an annotation is the one its file imports, by name, by alias or with a wildcard`() {
        // when
        val types =
            buildFiles(mapOf("Jpa.kt" to JPA, "Bare.kt" to BARE, "Aliased.kt" to ALIASED)).valueOrFail().types

        // then: an explicit import comes before a wildcard, and without an import a name is not Rialto's
        assertThat(types).containsOnlyKeys("Money")
        assertThat(types["Money"]).isEqualTo(
            TypeDecl.Value(properties = mapOf("currency" to Property(type = "string", maxLength = 3))),
        )
    }

    @Test
    fun `an annotation resolves as Kotlin resolves a name, a declaration of the package before a wildcard import`() {
        // when
        val types =
            buildFiles(
                mapOf(
                    "Own.kt" to "package example\n\nannotation class Length(val maxLength: Int)\n",
                    "Uses.kt" to
                        "package example\n\nimport dev.buijs.rialto.annotations.*\n\n" +
                        "@ValueObject\ndata class Name(@Length(maxLength = 3) val text: String)\n",
                    "Other.kt" to
                        "package other\n\nimport jakarta.persistence.*\n\n@Entity\ndata class Row(val id: Int)\n",
                    "Inside.kt" to
                        "package dev.buijs.rialto.annotations\n\n@ValueObject\ndata class Inside(val a: Int)\n",
                ),
            ).valueOrFail().types

        // then
        assertThat(types.keys).containsExactlyInAnyOrder("Name", "Inside")
        assertThat(types["Name"]).isEqualTo(TypeDecl.Value(properties = mapOf("text" to Property(type = "string"))))
    }

    @Test
    fun `an annotation is a class nested where it is written before it is Rialto's, as kotlinc finds it`() {
        // when
        val types = buildFiles(NESTED_ANNOTATIONS).valueOrFail().types

        // then
        assertThat(types).containsExactlyInAnyOrderEntriesOf(
            mapOf(
                "Kept" to TypeDecl.Value(properties = mapOf("x" to Property(type = "int32"))),
                "Own" to TypeDecl.Value(properties = mapOf("text" to Property(type = "string"))),
            ),
        )
    }

    @Test
    fun `an annotation that another import with a wildcard brings as well is ambiguous`() {
        // when
        val diagnostic = buildFiles(AMBIGUOUS_ANNOTATION).diagnostics.single()

        // then
        assertThat("${diagnostic.id} ${diagnostic.location} ${diagnostic.message}").isEqualTo(
            "RIALTO-E003 Row.kt:7:1 Row: @ValueObject is ambiguous with other.ValueObject, as both are imported with *",
        )
        assertThat(diagnostic.hint).isEqualTo("Import dev.buijs.rialto.annotations.ValueObject by its name")
    }

    @Test
    fun `an annotation that a wildcard import brings as a type alias as well is ambiguous`() {
        // when
        val diagnostic = buildFiles(AMBIGUOUS_ALIAS).diagnostics.single()

        // then
        assertThat("${diagnostic.id} ${diagnostic.location} ${diagnostic.message}").isEqualTo(
            "RIALTO-E003 Row.kt:7:1 Row: @ValueObject is ambiguous with other.ValueObject, as both are imported with *",
        )
    }

    @Test
    fun `the docs hold every place with the annotations it takes, in order`() {
        // given
        val section =
            DOCS
                .readText()
                .substringAfter(SECTION)
                .substringBefore("\n\n## ")
        val rows = ROW.findAll(section).map { it.groupValues[1] to names(it.groupValues[2]) }.toList()

        // expect
        assertThat(rows).containsExactlyElementsOf(AnnotationPlace.entries.map { it.title to it.annotations })
    }

    @Test
    fun `a hint names what a place takes`() {
        assertThat(
            AnnotationPlace.MEMBER.takes,
        ).isEqualTo("A member of an enum in the sealed form takes no annotation of Rialto")
        assertThat(AnnotationPlace.WRAPPED.takes).isEqualTo("The property of a wrapper takes @Decimal")
        assertThat(
            AnnotationPlace.VARIANT.takes,
        ).isEqualTo("A variant of a union takes @Entity, @ValueObject and @Variant")
    }

    /**
     * Returns the names of the annotations in a cell of the table, such as `Entity` for `@Entity`.
     *
     * The list is empty for a cell with `none`.
     */
    private fun names(cell: String): List<String> = NAME.findAll(cell).map { it.groupValues[1] }.toList()

    private companion object {
        const val SECTION = "## Where each annotation goes"

        /** Matches a row of the table, `| a place | what it takes |`, but not the header. */
        val ROW = Regex("""^\| ((?!Place )[a-z][^|]*?) \| ([^|]+) \|$""", RegexOption.MULTILINE)

        val NAME = Regex("""`@(\w+)`""")

        /** Kotlin's own annotations, which the wildcard import of the Rialto annotations does not shadow. */
        val FOREIGN =
            """
            @Deprecated("old")
            @Suppress("unused")
            data class Legacy(@Suppress("x") val a: String)

            @JvmInline
            @ValueObject
            value class Id(val v: String)
            """

        /** A JPA entity. Its import by name goes before the wildcard import of the Rialto annotations. */
        val JPA =
            """
            package example

            import dev.buijs.rialto.annotations.*
            import jakarta.persistence.Entity

            @Entity
            class JpaThing(val id: Long)
            """.trimIndent()

        /** An annotation named like a Rialto one, without an import, so it is not Rialto's. */
        val BARE =
            """
            package example

            @ValueObject
            class Bare(val id: Long)
            """.trimIndent()

        /** Rialto annotations imported by name and by alias. */
        val ALIASED =
            """
            package example

            import dev.buijs.rialto.annotations.Length
            import dev.buijs.rialto.annotations.ValueObject as RialtoValue

            @RialtoValue
            data class Money(@Length(maxLength = 3) val currency: String)
            """.trimIndent()

        /** Rialto annotations on places that do not take them, verified with Kotlin 2.4.21. */
        val PLACES =
            """
            @Entity
            data class Order(@Identity val id: UUID, @Source("a.b") val total: Int)

            @ValueObject
            data class Line(
                @Identity val id: UUID,
                @Role(RoleKind.CALLER) val quantity: Int,
                @Owned val order: Order,
                @Decimal(precision = 10, scale = 2) val code: String,
                @Decimal(precision = 10, scale = 2) val amounts: List<BigDecimal>,
                @Decimal(precision = 10, scale = 2) val price: BigDecimal?,
            )

            @ValueObject
            @JvmInline
            value class Email(@Length(maxLength = 80) val value: String)

            @Projection(source = Order::class)
            data class OrderView(@Length(maxLength = 3) val id: UUID)

            @Shape(source = Order::class)
            data class OrderInput(@Default("1", Phase.DECODE) val total: Int)

            data class Plain(@Length(maxLength = 3) val a: String, @Decimal(precision = 1, scale = 0) val b: String)

            enum class Size(@Length(maxLength = 3) val code: String) { S("s") }

            @Entity
            enum class Mood { HAPPY }

            @Union("kind")
            sealed interface Pay

            @Union("method")
            sealed interface Card : Pay

            data class Cash(val amount: Int) : Pay

            @Enumeration
            sealed interface Tier {
                @Variant("gold")
                data object Gold : Tier
            }

            @Entity
            @Shape(source = Order::class)
            data class Both(@Identity val id: UUID)
            """

        /** The annotations a property of a value takes, as the hint lists them. */
        const val PROPERTY =
            "@Reference, @Length, @Range, @Items, @Pattern, @Format, @Decimal, @Default, @RequiredWhen, " +
                "@AbsentWhen, @MinimumOf and @MaximumOf"

        /**
         * Annotations `ValueObject` and `Length` that are nested in classes of the sources, verified with kotlinc
         * 2.4.21.
         *
         * **Order.** A nested annotation goes before Rialto's, even when Rialto's is imported by name. This applies to
         * a class in the body of a class that nests or inherits the annotation, or whose companion nests it.
         *
         * **Rialto values.** Only `Own` and `Kept` are Rialto values. The annotation on `Own` is outside the body of
         * `Own`. `Kept` is in a class that implements an interface, and Kotlin inherits no nested class from an
         * interface.
         *
         * **Length.** The `@Length` on the property of `Own` is the nested one, so `text` gets no maximum length.
         */
        val NESTED_ANNOTATIONS =
            mapOf(
                "shop/Nested.kt" to
                    """
                    package shop

                    import dev.buijs.rialto.annotations.*

                    class Persistence {
                        annotation class ValueObject

                        @ValueObject
                        data class Row(val x: Int)
                    }

                    open class Base {
                        annotation class ValueObject
                    }

                    class Inherits : Base() {
                        @ValueObject
                        data class Inherited(val x: Int)
                    }

                    interface Marks {
                        annotation class ValueObject
                    }

                    class Implements : Marks {
                        @ValueObject
                        data class Kept(val x: Int)
                    }

                    class Holder {
                        companion object {
                            annotation class ValueObject
                        }

                        @ValueObject
                        data class InCompanion(val x: Int)
                    }

                    @ValueObject
                    data class Own(
                        @Length(maxLength = 3) val text: String,
                    ) {
                        annotation class ValueObject

                        annotation class Length(val maxLength: Int)
                    }
                    """.trimIndent(),
                "shop/Named.kt" to
                    """
                    package shop

                    import dev.buijs.rialto.annotations.ValueObject

                    class Named {
                        annotation class ValueObject

                        @ValueObject
                        data class Hidden(val x: Int)
                    }
                    """.trimIndent(),
            )

        /**
         * A `ValueObject` of `other.*` beside Rialto's, both imported with `*`. kotlinc 2.4.21 refuses it as ambiguous.
         */
        val AMBIGUOUS_ANNOTATION = besideRialto("annotation class ValueObject")

        /** The same with a type alias for `ValueObject`, which kotlinc 2.4.21 refuses as well. */
        val AMBIGUOUS_ALIAS = besideRialto("annotation class Real\n\ntypealias ValueObject = Real")

        /** Returns a source with [declarations] in `other`, and one that imports `other.*` beside Rialto's package. */
        private fun besideRialto(declarations: String): Map<String, String> =
            mapOf(
                "other/ValueObject.kt" to "package other\n\n$declarations\n",
                "shop/Row.kt" to
                    "package shop\n\nimport dev.buijs.rialto.annotations.*\nimport other.*\n\n" +
                    "@ValueObject\ndata class Row(val x: Int)\n",
            )
    }
}
