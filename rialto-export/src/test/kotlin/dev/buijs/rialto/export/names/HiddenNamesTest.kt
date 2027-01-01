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

import dev.buijs.rialto.core.diagnostics.api.Outcome
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.ContractInfo
import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.export.ExportTestBase
import dev.buijs.rialto.export.valueOrFail
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * Tests type aliases and type parameters that are used as the type of a property.
 *
 * The export finds each one where the compiler finds it, and there it hides a class with the same name. It is not a
 * type of the contract, so the property is reported as `RIALTO-E001`.
 *
 * The rules are those of kotlinc 2.4.21 and javac 25, which compiled each case.
 */
class HiddenNamesTest : ExportTestBase() {
    @Test
    fun `a type alias is found where a class of its place would be, and is no type`() {
        // when
        val findings = hints(buildFiles(ALIASES))

        // then
        assertThat(findings).containsExactlyInAnyOrder(
            "Own.a: 'Hidden' | $ALIAS",
            "Own.b: 'Names<Int>' | $ALIAS",
            "Plain.a: 'String' | $ALIAS",
            "Plain.b: 'Money' | $ALIAS",
            "Plain.c: 'UUID' | $ALIAS",
            "Plain.d: 'Label' | $ALIAS",
            "Plain.e: 'Words' | $ALIAS",
            "Plain.f: 'Left' | $ALIAS",
            "Plain.g: 'Outer.Left' | $ALIAS",
            "Plain.h: 'other.Label' | $ALIAS",
            "Plain.i: 'List<Money>' | $ALIAS",
            "Plain.j: 'Map<Money,kotlin.String>' | $ALIAS",
            "Plain.k: 'RootOuter.S' | $OTHER",
            "Plain.l: 'Hidden' | $OTHER",
            "Plain.m: 'Outer.Missing' | $OTHER",
            "Nested.a: 'S' | $ALIAS",
            "Nested.b: 'Code' | $ALIAS",
            "Nested.c: 'Tag' | $ALIAS",
            "In.a: 'Code' | $ALIAS",
            "In.b: 'S' | $ALIAS",
        )
    }

    @Test
    fun `a type alias is named in its hint as it is written`() {
        // when
        val diagnostics = buildFiles(ALIASES).diagnostics.filter { it.message.startsWith("Plain.g") }

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message} (${it.hint})" }).containsExactly(
            "RIALTO-E001 Plain.g: the type 'Outer.Left' has no contract type " +
                "(Left is a typealias, which the export does not read: write the type it stands for)",
        )
    }

    @Test
    fun `a Kotlin type parameter goes before every class of its name, and is no type`() {
        // when
        val findings = hints(buildFiles(PARAMETERS))

        // then
        assertThat(findings).containsExactlyInAnyOrder(
            "Generic.a: 'String' | $PARAMETER",
            "Generic.b: 'List<T>' | $PARAMETER",
            "Generic.c: 'Money' | $PARAMETER",
            "Generic.d: 'Inner' | $PARAMETER",
            "Generic.e: 'Held' | $PARAMETER",
            "Generic.f: 'Tag' | $PARAMETER",
            "Generic.g: 'Map<String,Int>' | $PARAMETER",
            "In.a: 'T' | $PARAMETER",
            "Deep.a: 'T' | $PARAMETER",
        )
    }

    @Test
    fun `a type parameter is named in its hint`() {
        // when
        val diagnostics = buildFiles(PARAMETERS).diagnostics.filter { it.message.startsWith("Generic.b") }

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message} (${it.hint})" }).containsExactly(
            "RIALTO-E001 Generic.b: the type 'List<T>' has no contract type " +
                "(T is a type parameter, which stands for no type of the contract: write the type the property " +
                "holds, in a class of its own for each)",
        )
    }

    @Test
    fun `a name that no type alias or type parameter reaches stands for its class`() {
        // when
        val types = buildFiles(UNHIDDEN).valueOrFail().types

        // then
        assertThat(types.keys)
            .containsExactlyInAnyOrder("Money", "S", "T", "Plain", "Nested", "Named", "In", "U", "Rec")
        assertThat(types.filterKeys { it in PROPERTIES }.mapValues { properties(it.value) })
            .containsExactlyInAnyOrderEntriesOf(
                mapOf(
                    "Plain" to mapOf("a" to "string", "b" to "uuid", "c" to "Money", "d" to "S"),
                    "Nested" to mapOf("a" to "T"),
                    "Named" to mapOf("a" to "string"),
                    "In" to mapOf("a" to "U"),
                    "Rec" to mapOf("a" to "int32"),
                ),
            )
    }

    @Test
    fun `a Java type parameter goes after a class its class declares and before one it inherits`() {
        // when
        val findings = hints(buildFiles(JAVA_PARAMETERS))

        // then
        assertThat(findings).containsExactlyInAnyOrder(
            "Generic.a: 'String' | $PARAMETER",
            "Generic.b: 'java.util.List<T>' | $PARAMETER",
            "Shadow.a: 'Held' | $PARAMETER",
            "In.a: 'T' | $PARAMETER",
            "Static.a: 'U' | $PARAMETER",
        )
    }

    @Test
    fun `a Java name that no type parameter reaches stands for its class`() {
        // when
        val types = buildFiles(JAVA_UNHIDDEN).valueOrFail().types

        // then
        assertThat(types.keys).containsExactlyInAnyOrder("Own", "Inner", "Heir", "Held")
        assertThat(properties(types.getValue("Own"))).containsExactlyEntriesOf(mapOf("a" to "Inner"))
        assertThat(properties(types.getValue("Heir"))).containsExactlyEntriesOf(mapOf("a" to "Held"))
    }

    @Test
    fun `a type alias is no source of a shape, also when the base has a type of its name`() {
        // given
        val base =
            Contract(
                rialto = "1.0.0",
                info = ContractInfo("base", "1.0.0"),
                types = mapOf("Code" to TypeDecl.Value(properties = mapOf("x" to Property(type = "int32")))),
            )

        // when
        val findings =
            build(
                kotlin =
                    """
                    typealias Code = String

                    @Shape(Code::class)
                    data class NewCode(val x: Int)
                    """,
                base = base,
            ).diagnostics.map { "${it.id} ${it.message}" }

        // then
        assertThat(findings).containsExactly(
            "RIALTO-E004 @Shape on NewCode: 'Code' is not an exported type or a type of the base",
        )
    }

    @Test
    fun `a type alias is not the enum of Rialto of its name, nor the type of a constant`() {
        // when
        val findings =
            findings(
                """
                typealias Phase = Thread.State
                typealias Small = Int

                const val MAX: Small = 3

                @ValueObject
                data class Line(
                    @Default(value = "1", phase = Phase.DECODE) val a: Int,
                    @Length(maxLength = MAX) val b: String,
                )
                """,
            )

        // then
        assertThat(findings).containsExactly(
            "RIALTO-E003 Line.a: @Default needs a value in JSON and a phase: Phase.DECODE, Phase.BUSINESS or " +
                "Phase.STORAGE",
            "RIALTO-E003 Line.b: @Length(maxLength = MAX): example.MAX is no constant: a constant is of a " +
                "primitive type " +
                "or String",
        )
    }

    /**
     * Returns each finding as `property: type | kind`, after checking that it is `RIALTO-E001`.
     *
     * The kind is [ALIAS] or [PARAMETER] when the hint says that the name is one. Otherwise the kind is the hint up to
     * its first comma.
     */
    private fun hints(outcome: Outcome<Contract>): List<String> =
        outcome.diagnostics.map { finding ->
            assertThat(finding.id).isEqualTo("RIALTO-E001")
            val property = finding.message.substringBefore(": the type ")
            val type = finding.message.substringAfter(": the type ").substringBefore(" has no contract type")
            val hint = finding.hint.orEmpty()
            "$property: $type | " + (listOf(ALIAS, PARAMETER).firstOrNull { it in hint } ?: hint.substringBefore(','))
        }

    private fun properties(type: TypeDecl): Map<String, String> =
        (type as TypeDecl.Value).properties.mapValues { it.value.type }

    private companion object {
        const val ALIAS = "is a typealias"
        const val PARAMETER = "is a type parameter"
        const val OTHER = "Use a supported scalar"
        val PROPERTIES = setOf("Plain", "Nested", "Named", "In", "Rec")

        /**
         * Type aliases in each place where a class can be found.
         *
         * **Places.** The aliases are in these places:
         *
         * - nested in the class itself, in a class around it, in a superclass or in the companion
         * - imported by name, also with another name
         * - in the package, also in another file
         * - imported with `*`
         *
         * **Order.** An alias of the package goes before a class that is imported with `*` or by default.
         *
         * **Limits.** A `private` alias is only known in its own file. An alias in the unnamed package is only known in
         * that package.
         */
        val ALIASES =
            mapOf(
                "Root.kt" to
                    """
                    class RootOuter {
                        typealias S = Int
                    }
                    """.trimIndent(),
                "other/Other.kt" to
                    """
                    package other

                    import dev.buijs.rialto.annotations.*

                    typealias Label = Int
                    typealias Text = Int

                    @ValueObject
                    data class Money(val amount: Int)

                    class Outer {
                        typealias Left = Int
                    }
                    """.trimIndent(),
                "p/Aliases.kt" to
                    """
                    package p

                    import dev.buijs.rialto.annotations.*

                    typealias String = Int
                    typealias Money = Int
                    typealias Names<T> = List<T>
                    private typealias Hidden = Int

                    @ValueObject
                    data class Own(val a: Hidden, val b: Names<Int>)
                    """.trimIndent(),
                "p/Types.kt" to
                    """
                    package p

                    import dev.buijs.rialto.annotations.*
                    import java.util.*
                    import other.*
                    import other.Outer.Left
                    import other.Text as Words

                    typealias UUID = Int

                    open class Base {
                        typealias S = Int
                    }

                    @ValueObject
                    data class Plain(
                        val a: String,
                        val b: Money,
                        val c: UUID,
                        val d: Label,
                        val e: Words,
                        val f: Left,
                        val g: Outer.Left,
                        val h: other.Label,
                        val i: List<Money>,
                        val j: Map<Money, kotlin.String>,
                        val k: RootOuter.S,
                        val l: Hidden,
                        val m: Outer.Missing,
                    )

                    @ValueObject
                    data class Nested(val a: S, val b: Code, val c: Tag) : Base() {
                        typealias Code = Int

                        @ValueObject
                        data class In(val a: Code, val b: S)

                        companion object {
                            typealias Tag = Int
                        }
                    }
                    """.trimIndent(),
            )

        /**
         * Kotlin type parameters with the name of a class that would otherwise be found.
         *
         * That class is imported by default, in the package, nested in the class, inherited or nested in the companion.
         * Some type parameters belong to a class around an `inner` class.
         */
        val PARAMETERS =
            mapOf(
                "p/Generic.kt" to
                    """
                    package p

                    import dev.buijs.rialto.annotations.*

                    @ValueObject
                    data class Money(val amount: Int)

                    open class Base {
                        @ValueObject
                        data class Held(val x: Int)
                    }

                    @ValueObject
                    data class Generic<String, T : Any, Money, Inner, Held, Tag>(
                        val a: String,
                        val b: List<T>,
                        val c: Money,
                        val d: Inner,
                        val e: Held,
                        val f: Tag,
                        val g: Map<String, Int>,
                    ) : Base() {
                        @ValueObject
                        data class Inner(val x: Int)

                        companion object {
                            @ValueObject
                            data class Tag(val x: Int)
                        }
                    }

                    class Holder<T> {
                        @ValueObject
                        inner class In(val a: T) {
                            @ValueObject
                            inner class Deep(val a: T)
                        }
                    }
                    """.trimIndent(),
            )

        /**
         * Names that no type alias or type parameter reaches, so that they stand for their class.
         *
         * These rules decide:
         *
         * - An import by name goes before a type alias of the package.
         * - A class that is imported by default goes before an alias that is imported with `*`.
         * - A class of the package goes before an alias that is imported with `*`.
         * - A `private` alias of another file is not known.
         * - A class that is not `inner` does not know the type parameters of the class around it.
         * - A class nested in an `inner` class goes before those type parameters.
         * - A Java source knows no Kotlin type alias.
         *
         * The name `Entity` is a type alias of the package here and not Rialto's annotation, so `Unseen` is not
         * exported.
         */
        val UNHIDDEN =
            mapOf(
                "other/Other.kt" to
                    """
                    package other

                    import dev.buijs.rialto.annotations.*

                    typealias String = Int

                    @ValueObject
                    data class Money(val amount: Int)

                    class Outer {
                        typealias S = Int
                    }
                    """.trimIndent(),
                "q/Aliases.kt" to
                    """
                    package q

                    private typealias String = Int
                    typealias UUID = Int
                    typealias Money = Int
                    typealias Integer = String
                    typealias Entity = Suppress
                    """.trimIndent(),
                "q/Rec.java" to
                    """
                    package q;

                    import dev.buijs.rialto.annotations.*;

                    @ValueObject
                    public record Rec(Integer a) {}
                    """.trimIndent(),
                "q/Types.kt" to
                    """
                    package q

                    import dev.buijs.rialto.annotations.*
                    import java.util.UUID
                    import other.*
                    import other.Money
                    import other.Outer.*

                    @ValueObject
                    data class S(val x: Int)

                    @ValueObject
                    data class T(val x: Int)

                    @ValueObject
                    data class Plain(
                        val a: String,
                        val b: UUID,
                        val c: Money,
                        val d: S,
                    )

                    class Holder<T> {
                        @ValueObject
                        data class Nested(val a: T)
                    }

                    class Other<String> {
                        @ValueObject
                        data class Named(val a: String)
                    }

                    class Deep<U> {
                        @ValueObject
                        inner class In(val a: U) {
                            @ValueObject
                            inner class U(val x: Int)
                        }
                    }

                    @Entity
                    class Unseen(val x: Int)
                    """.trimIndent(),
            )

        /**
         * Java type parameters with the name of a class that would otherwise be found.
         *
         * That class is in `java.lang`, is inherited, or is declared by an enclosing class. Inside a record, javac also
         * finds the type parameter of an enclosing class, and then refuses it.
         */
        val JAVA_PARAMETERS =
            mapOf(
                "g/Generic.java" to
                    """
                    package g;

                    import dev.buijs.rialto.annotations.*;

                    @ValueObject
                    public record Generic<String, T>(String a, java.util.List<T> b) {}
                    """.trimIndent(),
                "g/Has.java" to
                    """
                    package g;

                    import dev.buijs.rialto.annotations.*;

                    public interface Has {
                        @ValueObject
                        record Held(int x) {}
                    }
                    """.trimIndent(),
                "g/Shadow.java" to
                    """
                    package g;

                    import dev.buijs.rialto.annotations.*;

                    @ValueObject
                    public record Shadow<Held>(Held a) implements Has {}
                    """.trimIndent(),
                "g/Outer.java" to
                    """
                    package g;

                    import dev.buijs.rialto.annotations.*;

                    public class Outer<U> {
                        @ValueObject
                        public record T(int x) {}

                        @ValueObject
                        public record In<T>(T a) {}

                        @ValueObject
                        public record Static(U a) {}
                    }
                    """.trimIndent(),
            )

        /**
         * Java names that stand for their class.
         *
         * A class nested in a record goes before the type parameter of that record. An inherited class is found without
         * an import.
         */
        val JAVA_UNHIDDEN =
            mapOf(
                "h/Has.java" to
                    """
                    package h;

                    import dev.buijs.rialto.annotations.*;

                    public interface Has {
                        @ValueObject
                        record Held(int x) {}
                    }
                    """.trimIndent(),
                "h/Own.java" to
                    """
                    package h;

                    import dev.buijs.rialto.annotations.*;

                    @ValueObject
                    public record Own<Inner>(Inner a) {
                        @ValueObject
                        public record Inner(int x) {}
                    }
                    """.trimIndent(),
                "h/Heir.java" to
                    """
                    package h;

                    import dev.buijs.rialto.annotations.*;

                    @ValueObject
                    public record Heir<T>(Held a) implements Has {}
                    """.trimIndent(),
            )
    }
}
