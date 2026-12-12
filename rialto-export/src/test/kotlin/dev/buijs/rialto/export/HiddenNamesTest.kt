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

import dev.buijs.rialto.core.diagnostics.Outcome
import dev.buijs.rialto.core.model.Contract
import dev.buijs.rialto.core.model.Info
import dev.buijs.rialto.core.model.Property
import dev.buijs.rialto.core.model.TypeDecl
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * A type alias and a type parameter as the name of a type: each is found where the compiler finds it, hides a class
 * of its name there, and is no type of the contract (`RIALTO-E001`). The rules are those of kotlinc 2.4.21 and javac
 * 25, which compiled each case.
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
                info = Info("base", "1.0.0"),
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

                @Value
                data class Line(
                    @Default(value = "1", phase = Phase.DECODE) val a: Int,
                    @Length(max = MAX) val b: String,
                )
                """,
            )

        // then
        assertThat(findings).containsExactly(
            "RIALTO-E003 Line.a: @Default needs a value in JSON and a phase: Phase.DECODE, Phase.BUSINESS or " +
                "Phase.STORAGE",
            "RIALTO-E003 Line.b: @Length(max = MAX): example.MAX is no constant: a constant is of a primitive type " +
                "or String",
        )
    }

    /** Each finding as the property, the type as written, and what its hint says the name is. */
    private fun hints(outcome: Outcome<Contract>): List<String> =
        outcome.diagnostics.map { finding ->
            assertThat(finding.id).isEqualTo("RIALTO-E001")
            val property = finding.message.substringBefore(": the type ")
            val type = finding.message.substringAfter(": the type ").substringBefore(" has no contract type")
            val hint = finding.hint!!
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
         * Type aliases at each place a class is found: nested in the class or one around it, inherited, in the
         * companion, imported by name, also with another name, in the package, also in another file, and imported
         * with `*`. One of the package goes before a class imported with `*` or by default. A `private` one is
         * known in its file only, and one of the package without a name in that package only.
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

                    @Value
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

                    @Value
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

                    @Value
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

                    @Value
                    data class Nested(val a: S, val b: Code, val c: Tag) : Base() {
                        typealias Code = Int

                        @Value
                        data class In(val a: Code, val b: S)

                        companion object {
                            typealias Tag = Int
                        }
                    }
                    """.trimIndent(),
            )

        /**
         * Type parameters named as a class imported by default, of the package, nested in the class, inherited and
         * of the companion, and those of a class around an `inner` class.
         */
        val PARAMETERS =
            mapOf(
                "p/Generic.kt" to
                    """
                    package p

                    import dev.buijs.rialto.annotations.*

                    @Value
                    data class Money(val amount: Int)

                    open class Base {
                        @Value
                        data class Held(val x: Int)
                    }

                    @Value
                    data class Generic<String, T : Any, Money, Inner, Held, Tag>(
                        val a: String,
                        val b: List<T>,
                        val c: Money,
                        val d: Inner,
                        val e: Held,
                        val f: Tag,
                        val g: Map<String, Int>,
                    ) : Base() {
                        @Value
                        data class Inner(val x: Int)

                        companion object {
                            @Value
                            data class Tag(val x: Int)
                        }
                    }

                    class Holder<T> {
                        @Value
                        inner class In(val a: T) {
                            @Value
                            inner class Deep(val a: T)
                        }
                    }
                    """.trimIndent(),
            )

        /**
         * Names that stand for their class: an import by name goes before a type alias of the package, a class
         * imported by default before one imported with `*`, and a class of the package before an alias imported with
         * `*`; a `private` alias of another file is not known; a class that is not `inner` does not know the type
         * parameters of the class around it; a class nested in an `inner` class goes before those; and a Java source
         * knows no Kotlin type alias. An annotation is a type alias of the package before it is Rialto's, so `Unseen`
         * is not exported.
         */
        val UNHIDDEN =
            mapOf(
                "other/Other.kt" to
                    """
                    package other

                    import dev.buijs.rialto.annotations.*

                    typealias String = Int

                    @Value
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

                    @Value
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

                    @Value
                    data class S(val x: Int)

                    @Value
                    data class T(val x: Int)

                    @Value
                    data class Plain(
                        val a: String,
                        val b: UUID,
                        val c: Money,
                        val d: S,
                    )

                    class Holder<T> {
                        @Value
                        data class Nested(val a: T)
                    }

                    class Other<String> {
                        @Value
                        data class Named(val a: String)
                    }

                    class Deep<U> {
                        @Value
                        inner class In(val a: U) {
                            @Value
                            inner class U(val x: Int)
                        }
                    }

                    @Entity
                    class Unseen(val x: Int)
                    """.trimIndent(),
            )

        /**
         * Java type parameters named as a class of `java.lang`, as one its class inherits, and as one an enclosing
         * class declares; javac finds that of an enclosing class from a record as well, and then refuses it.
         */
        val JAVA_PARAMETERS =
            mapOf(
                "g/Generic.java" to
                    """
                    package g;

                    import dev.buijs.rialto.annotations.*;

                    @Value
                    public record Generic<String, T>(String a, java.util.List<T> b) {}
                    """.trimIndent(),
                "g/Has.java" to
                    """
                    package g;

                    import dev.buijs.rialto.annotations.*;

                    public interface Has {
                        @Value
                        record Held(int x) {}
                    }
                    """.trimIndent(),
                "g/Shadow.java" to
                    """
                    package g;

                    import dev.buijs.rialto.annotations.*;

                    @Value
                    public record Shadow<Held>(Held a) implements Has {}
                    """.trimIndent(),
                "g/Outer.java" to
                    """
                    package g;

                    import dev.buijs.rialto.annotations.*;

                    public class Outer<U> {
                        @Value
                        public record T(int x) {}

                        @Value
                        public record In<T>(T a) {}

                        @Value
                        public record Static(U a) {}
                    }
                    """.trimIndent(),
            )

        /** A Java class nested in a record goes before its type parameter, and an inherited one is found without. */
        val JAVA_UNHIDDEN =
            mapOf(
                "h/Has.java" to
                    """
                    package h;

                    import dev.buijs.rialto.annotations.*;

                    public interface Has {
                        @Value
                        record Held(int x) {}
                    }
                    """.trimIndent(),
                "h/Own.java" to
                    """
                    package h;

                    import dev.buijs.rialto.annotations.*;

                    @Value
                    public record Own<Inner>(Inner a) {
                        @Value
                        public record Inner(int x) {}
                    }
                    """.trimIndent(),
                "h/Heir.java" to
                    """
                    package h;

                    import dev.buijs.rialto.annotations.*;

                    @Value
                    public record Heir<T>(Held a) implements Has {}
                    """.trimIndent(),
            )
    }
}
