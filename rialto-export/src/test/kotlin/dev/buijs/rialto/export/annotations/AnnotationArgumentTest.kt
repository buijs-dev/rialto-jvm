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

import dev.buijs.rialto.annotations.Phase
import dev.buijs.rialto.annotations.RoleKind
import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.PropertyDefaultPhase
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.export.ExportTestBase
import dev.buijs.rialto.export.valueOrFail
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * Tests how the arguments of a Rialto annotation are checked and read.
 *
 * Each argument is checked against the declaration of its annotation, as Kotlin does. A valid argument is read as the
 * constant it stands for. A mistake is reported as `RIALTO-E003`.
 */
class AnnotationArgumentTest : ExportTestBase() {
    @Test
    fun `an argument without a default that is missing is reported by its name`() {
        // expect
        assertThat(findings(MISSING_ARGUMENTS)).containsExactly(
            "RIALTO-E003 Odd.amount: @Decimal needs the argument scale",
            "RIALTO-E003 Odd.price: @Decimal needs the argument precision",
            "RIALTO-E003 Odd.noPhase: @Default needs the argument phase",
            "RIALTO-E003 Odd.noValue: @Default needs the argument value",
            "RIALTO-E003 Odd.other: @AbsentWhen needs the argument property",
            "RIALTO-E003 ThingInput.other: @Role needs the argument value",
            "RIALTO-E003 Nothing: @Union needs the argument discriminator",
            "RIALTO-E003 Summary: @Projection needs the argument source",
            "RIALTO-E003 Loose: @Shape needs the argument source",
        )
    }

    @Test
    fun `an argument that is no value of its parameter is reported`() {
        // expect
        assertThat(
            findings(
                """
                @ValueObject
                data class Odd(
                    @Length(maxLength = MAX) val name: String,
                    @Range(minimum = "low") val score: Int,
                )
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 Odd.name: @Length(maxLength = MAX) is not a literal or a constant of the sources",
            "RIALTO-E003 Odd.score: @Range(minimum = \"low\") is not a number",
        )
    }

    @Test
    fun `an annotation is checked against its declaration, as Kotlin checks it`() {
        // when
        val diagnostics = build(SIGNATURES).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-E003 Order: @Entity has no argument aggregate",
            "RIALTO-E003 Order.id: @Identity has no argument at position 1",
            "RIALTO-E003 Checked.a: @Length has no argument maximum",
            "RIALTO-E003 Checked.b: @Pattern has no argument at position 2",
            "RIALTO-E003 Checked.c: @Length has minLength twice",
            "RIALTO-E003 Checked.d: @Length is written twice, but it is not repeatable",
            "RIALTO-E003 Checked.e: @Pattern needs the argument value",
            "RIALTO-E003 Checked.g: @RequiredWhen has members twice",
            "RIALTO-E003 Checked.i: @RequiredWhen(members = \"a\") is not an array of strings",
            "RIALTO-E003 Checked.j: @AbsentWhen(members = \"a\") is not an array of strings",
        )
        assertThat(diagnostics.mapNotNull { it.hint }.distinct()).containsExactly(
            "It is declared as @Entity(aggregateRoot = …, invariant = …)",
            "It is declared as @Identity()",
            "It is declared as @Length(minLength = …, maxLength = …)",
            "It is declared as @Pattern(value)",
            "It is declared as @RequiredWhen(property, vararg members)",
        )
    }

    @Test
    fun `an empty argument without a default is reported, as it has no value`() {
        // expect
        assertThat(findings(EMPTY)).containsExactly(
            "RIALTO-E003 Empty.a: @Pattern(value = \"\") is empty",
            "RIALTO-E003 Empty.b: @Format(value = \"\") is empty",
            "RIALTO-E003 Empty.c: @MinimumOf(value = \"\") is empty",
            "RIALTO-E003 Empty.d: @MaximumOf(value = \"\") is empty",
            "RIALTO-E003 Empty.e: @RequiredWhen(property = \"\") is empty",
            "RIALTO-E003 Empty.f: @AbsentWhen(members = [\"x\",\"\"]) holds an empty string",
            "RIALTO-E003 Summary.a: @Source(value = \"\") is empty",
            "RIALTO-E003 Nameless: @Union(discriminator = \"\") is empty",
            "RIALTO-E003 Card: @Variant(value = \"\") is empty",
        )
    }

    @Test
    fun `a source that is not a class literal is reported`() {
        // expect
        assertThat(findings(CLASS_LITERALS)).containsExactly(
            "RIALTO-E003 Summary: @Projection(source = \"Thing\") is not a class literal",
            "RIALTO-E003 Input: @Shape(source = 1) is not a class literal",
        )
    }

    @Test
    fun `an argument may be a constant of the sources, or an expression of constants`() {
        // when
        val types =
            build(
                kotlin =
                    """
                    const val EMAIL = "^.+@.+$"
                    const val MAX = 80

                    object Limits {
                        const val CODE = 3
                    }

                    @ValueObject
                    data class Contact(
                        @Pattern(EMAIL) @Length(maxLength = MAX) val email: String,
                        @Length(Limits.CODE, Limits.CODE) val code: String,
                        @Pattern("^" + "[a-z]+" + "$") val tag: String,
                        @Length(maxLength = NAME) val name: String,
                    )
                    """,
                other = "const val NAME = 40",
            ).valueOrFail().types

        // then
        assertThat(types["Contact"]).isEqualTo(
            TypeDecl.Value(
                properties =
                    mapOf(
                        "email" to Property(type = "string", maxLength = 80, pattern = "^.+@.+$"),
                        "code" to Property(type = "string", minLength = 3, maxLength = 3),
                        "tag" to Property(type = "string", pattern = "^[a-z]+$"),
                        "name" to Property(type = "string", maxLength = 40),
                    ),
            ),
        )
        assertThat(findings("@ValueObject\ndata class Odd(@Pattern(UNKNOWN) val text: String)")).containsExactly(
            "RIALTO-E003 Odd.text: @Pattern(value = UNKNOWN) is not a literal or a constant of the sources",
        )
    }

    @Test
    fun `an argument of the wrong kind is reported, at the class or at its property`() {
        // expect
        assertThat(findings(WRONG_KINDS)).containsExactly(
            "RIALTO-E003 Summary.id: @Source(value = UNKNOWN) is not a literal or a constant of the sources",
            "RIALTO-E003 Mood: @Enumeration(extensible = 1) is not true or false",
            "RIALTO-E003 Thing: @Entity(aggregateRoot = \"yes\") is not true or false",
            "RIALTO-E003 Thing.name: @Length(maxLength = \"80\") is not a count: 0 or more, or -1 for no bound",
            "RIALTO-E003 Thing.name: @Pattern(value = 1) is not a string",
            "RIALTO-E003 Thing.long: @Length(maxLength = 3000000000) is not a count: 0 or more, or -1 for no bound",
            "RIALTO-E003 Thing.suffixed: @Length(maxLength = 5L) is not a count: 0 or more, or -1 for no bound",
            "RIALTO-E003 Thing.letter: @Length(maxLength = 'A') is not a count: 0 or more, or -1 for no bound",
            "RIALTO-E003 Thing.wide: @Decimal(precision = 10L) is not an Int",
            "RIALTO-E003 Thing.price: @Decimal(precision = \"10\") is not an Int",
            "RIALTO-E003 Thing.cost: @Decimal(scale = UNKNOWN) is not a literal or a constant of the sources",
            "RIALTO-E003 Thing.a: @AbsentWhen(members = [1]) is not an array of strings",
            "RIALTO-E003 Thing.b: @AbsentWhen(members = 1) is not an array of strings",
            "RIALTO-E003 Thing.c: @RequiredWhen(members = 1) is not a string",
            "RIALTO-E003 Thing.d: @RequiredWhen(members = \"\") is empty",
            "RIALTO-E003 Thing.e: @RequiredWhen(members = [\"e\"]) is not a string",
            "RIALTO-E001 Thing.any: the type 'List<*>' has no contract type",
            "RIALTO-E001 Thing.keyed: the type 'Map<String?,Int>' has no contract type",
        )
    }

    @Test
    fun `an enum argument is an entry of its enum of Rialto, as the imports tell it`() {
        // when
        val types = buildFiles(ENUM_ARGUMENTS).valueOrFail().types

        // then
        assertThat(types.mapValues { (_, type) -> phases(type) }).containsExactlyInAnyOrderEntriesOf(
            mapOf(
                "Star" to listOf(PropertyDefaultPhase.DECODE, PropertyDefaultPhase.BUSINESS),
                "Alias" to
                    listOf(PropertyDefaultPhase.BUSINESS, PropertyDefaultPhase.DECODE, PropertyDefaultPhase.STORAGE),
                "All" to listOf(PropertyDefaultPhase.STORAGE),
            ),
        )
    }

    @Test
    fun `an entry of another enum, of a class of the sources or without an import is no enum argument`() {
        // when
        val findings = buildFiles(NO_ENUM_ARGUMENTS).diagnostics.map { "${it.id} ${it.message}" }

        // then
        assertThat(findings).containsExactly(
            "RIALTO-E003 Own.a: @Default needs a value in JSON and a phase: $PHASES",
            "RIALTO-E003 Other.a: @Default needs a value in JSON and a phase: $PHASES",
            "RIALTO-E003 Other.b: @Default needs a value in JSON and a phase: $PHASES",
            "RIALTO-E003 Other.c: @Default needs a value in JSON and a phase: $PHASES",
            "RIALTO-E003 OtherInput.a: @Role needs a role: $ROLES",
        )
    }

    @Test
    fun `every phase and every role of the annotations is one the export reads`() {
        // given
        val phases = Phase.entries.joinToString("\n") { "@Default(value = \"1\", phase = Phase.$it) val p$it: Int," }
        val plain = RoleKind.entries.joinToString("\n") { "val p$it: Int," }
        val roles = RoleKind.entries.joinToString("\n") { "@Role(RoleKind.$it${provider(it)}) val p$it: Int," }
        val source =
            "@ValueObject\ndata class Phases(\n$phases\n)\n\n@ValueObject\ndata class Plain(\n$plain\n)\n\n" +
                "@Shape(Plain::class)\ndata class Roles(\n$roles\n)"

        // when
        val contract = build(source).valueOrFail()

        // then
        assertThat(phases(contract.types.getValue("Phases")).map { it?.name }).isEqualTo(Phase.entries.map { it.name })
        assertThat(
            contract.shapes
                .getValue("Roles")
                .properties.values
                .map { it.role.name },
        ).isEqualTo(RoleKind.entries.map { it.name })
    }

    /** Returns the `provider` argument that the role `APPLICATION` needs after it, or nothing for any other role. */
    private fun provider(role: RoleKind): String = if (role == RoleKind.APPLICATION) ", provider = \"p\"" else ""

    private companion object {
        const val WRONG_KINDS =
            """
            @Projection(Thing::class)
            data class Summary(@Source(UNKNOWN) val id: UUID)

            @Enumeration(extensible = 1)
            enum class Mood { calm }

            @Entity(aggregateRoot = "yes", invariant = "")
            data class Thing(
                @Identity val id: UUID,
                @Pattern(1) @Length(maxLength = "80") val name: String,
                @Length(maxLength = 3000000000) val long: String,
                @Length(maxLength = 5L) val suffixed: String,
                @Length(maxLength = 'A') val letter: String,
                @Decimal(precision = 10L, scale = 2) val wide: BigDecimal,
                @Decimal(precision = "10", scale = 2) val price: BigDecimal,
                @Decimal(precision = 10, scale = UNKNOWN) val cost: BigDecimal,
                @AbsentWhen(property = "name", members = [1]) val a: String?,
                @AbsentWhen(property = "name", members = 1) val b: String?,
                @RequiredWhen("name", 1) val c: String?,
                @RequiredWhen("name", "") val d: String?,
                @RequiredWhen("name", "x", ["e"]) val e: String?,
                val any: List<*>,
                val keyed: Map<String?, Int>,
            )
            """

        /**
         * Arguments that Kotlin refuses.
         *
         * They use a name or a position that the annotation lacks, are given twice, are missing, or are one string for a
         * `vararg` that needs an array. Only `h` is accepted, because it passes its members by position.
         */
        const val SIGNATURES =
            """
            @Entity(aggregate = true)
            data class Order(@Identity("x") val id: UUID)

            @ValueObject
            data class Checked(
                @Length(maximum = 80) val a: String,
                @Pattern("x", "y") val b: String,
                @Length(1, minLength = 2) val c: String,
                @Length(minLength = 1) @Length(maxLength = 2) val d: String,
                @Pattern val e: String,
                @RequiredWhen("kind", "a", members = ["b"]) val g: String?,
                @RequiredWhen("kind", "a", "b") val h: String?,
                @RequiredWhen("kind", members = "a") val i: String?,
                @AbsentWhen("kind", *"a") val j: String?,
            )
            """

        /** Empty strings for arguments without a default, including one of the members of `@AbsentWhen`. */
        const val EMPTY =
            """
            @ValueObject
            data class Empty(
                @Pattern("") val a: String,
                @Format("") val b: String,
                @MinimumOf("") val c: Int,
                @MaximumOf("") val d: Int,
                @RequiredWhen("", "x") val e: String?,
                @AbsentWhen(property = "kind", members = ["x", ""]) val f: String?,
            )

            @Projection(Empty::class)
            data class Summary(@Source("") val a: String)

            @Union("")
            sealed interface Nameless

            data class One(val n: String) : Nameless

            data class Two(val n: String) : Nameless

            @Union("kind")
            sealed interface Pay

            @Variant("")
            data class Card(val n: String) : Pay

            data class Cash(val n: String) : Pay
            """

        /** A source given as a string and as a number, where a class literal belongs. */
        const val CLASS_LITERALS =
            """
            @Entity
            data class Thing(@Identity val id: UUID)

            @Projection(source = "Thing")
            data class Summary(val id: UUID)

            @Shape(1)
            data class Input(val id: UUID)
            """

        /** Annotations that each lack an argument without a default. */
        const val MISSING_ARGUMENTS =
            """
            @ValueObject
            data class Odd(
                @Decimal(precision = 10) val amount: BigDecimal,
                @Decimal(scale = 2) val price: BigDecimal,
                @Default("1") val noPhase: Int,
                @Default(phase = Phase.DECODE) val noValue: Int,
                @AbsentWhen(members = ["a"]) val other: String?,
            )

            @Entity
            data class Thing(@Identity val id: UUID, val other: String)

            @Shape(Thing::class)
            data class ThingInput(
                @Role(provider = "p") val other: String,
            )

            @Union
            sealed interface Nothing

            @Projection
            data class Summary(val id: UUID)

            @Shape(partial = true)
            data class Loose(val id: UUID)
            """

        /**
         * Phases written in every form that kotlinc 2.4.21 compiles.
         *
         * There are two forms:
         *
         * - `Phase.X`, where `Phase` is imported with `*` or by an alias, or is written with its full package.
         * - The entry alone, which is imported by name, by an alias or with `Phase.*`.
         */
        val ENUM_ARGUMENTS =
            mapOf(
                "shop/Star.kt" to
                    """
                    package shop

                    import dev.buijs.rialto.annotations.*

                    @ValueObject
                    data class Star(
                        @Default(value = "1", phase = Phase.DECODE) val a: Int,
                        @Default(value = "2", phase = dev.buijs.rialto.annotations.Phase.BUSINESS) val b: Int,
                    )
                    """.trimIndent(),
                "shop/Alias.kt" to
                    """
                    package shop

                    import dev.buijs.rialto.annotations.Default
                    import dev.buijs.rialto.annotations.Phase as P
                    import dev.buijs.rialto.annotations.Phase.DECODE
                    import dev.buijs.rialto.annotations.Phase.STORAGE as LAST
                    import dev.buijs.rialto.annotations.ValueObject

                    @ValueObject
                    data class Alias(
                        @Default(value = "1", phase = P.BUSINESS) val a: Int,
                        @Default(value = "2", phase = DECODE) val b: Int,
                        @Default(value = "3", phase = LAST) val c: Int,
                    )
                    """.trimIndent(),
                "shop/All.kt" to
                    """
                    package shop

                    import dev.buijs.rialto.annotations.*
                    import dev.buijs.rialto.annotations.Phase.*

                    @ValueObject
                    data class All(
                        @Default(value = "1", phase = STORAGE) val a: Int,
                    )
                    """.trimIndent(),
            )

        /**
         * Enum arguments that are not an entry of the right Rialto enum. kotlinc compiles none of them.
         *
         * The phases are:
         *
         * - an entry of a class `Phase` of the sources, which hides Rialto's
         * - an entry of `RoleKind`
         * - an entry alone that no import brings
         * - an entry alone that an import brings from another enum
         *
         * The role is an entry of `Phase`.
         */
        val NO_ENUM_ARGUMENTS =
            mapOf(
                "own/Own.kt" to
                    """
                    package own

                    import dev.buijs.rialto.annotations.*

                    enum class Phase { DECODE }

                    @ValueObject
                    data class Own(
                        @Default(value = "1", phase = Phase.DECODE) val a: Int,
                    )
                    """.trimIndent(),
                "shop/Other.kt" to
                    """
                    package shop

                    import dev.buijs.rialto.annotations.*
                    import own.Phase.DECODE

                    @ValueObject
                    data class Other(
                        @Default(value = "1", phase = RoleKind.STORAGE) val a: Int,
                        @Default(value = "2", phase = BUSINESS) val b: Int,
                        @Default(value = "3", phase = DECODE) val c: Int,
                    )

                    @Shape(Other::class)
                    data class OtherInput(
                        @Role(Phase.STORAGE) val a: Int,
                    )
                    """.trimIndent(),
            )
    }
}
