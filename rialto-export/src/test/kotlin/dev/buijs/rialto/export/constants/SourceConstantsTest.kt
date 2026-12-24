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

package dev.buijs.rialto.export.constants

import dev.buijs.rialto.export.jvmsource.Expr
import dev.buijs.rialto.export.jvmsource.JavaLexer
import dev.buijs.rialto.export.jvmsource.JavaParser
import dev.buijs.rialto.export.jvmsource.KotlinLexer
import dev.buijs.rialto.export.jvmsource.KotlinParser
import dev.buijs.rialto.export.jvmsource.SourceFile
import dev.buijs.rialto.export.names.SourceClasses
import dev.buijs.rialto.export.names.SourceScope
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Path

/** Tests that [SourceConstants] computes constant expressions as the Kotlin and Java compilers do for annotations. */
class SourceConstantsTest {
    private val example = file(CONSTANTS)
    private val unpackaged = file(UNPACKAGED)
    private val imports = javaFile(JAVA_IMPORTS)
    private val files = listOf(example, file(OTHER), unpackaged, javaFile(JAVA), imports, file(KOTLIN_TYPED))
    private val constants = SourceConstants(files, SourceClasses(files))

    @Test
    fun `a string concatenates the text of each value`() {
        // expect
        assertThat(value("TEXT")).isEqualTo("a1ctrue1.52b")
    }

    @Test
    fun `a string concatenates after a value too, as Java writes it, where Kotlin only adds to a string`() {
        // expect
        assertThat(value("JavaLimits.NUMBER_TEXT")).isEqualTo("1a")
        assertThat(value("NUMBER_TEXT")).isNull()
    }

    @Test
    fun `a Java constant is a static final field of any class, or a field of an interface`() {
        // expect
        assertThat(listOf("JavaLimits.MAX", "example.JavaLimits.MAX", "JavaInterface.IN_INTERFACE").map(::value))
            .containsExactly(5, 5, 8)
        assertThat(listOf("JavaLimits.notFinal", "JavaLimits.notStatic").map(::value)).containsOnlyNulls()
    }

    @Test
    fun `arithmetic of two Ints is an Int, and with a Double a Double`() {
        // expect
        assertThat(listOf("WHOLE", "PLUS_ZERO", "DECIMAL", "MIXED", "NEGATIVE", "MOD_ZERO").map(::value))
            .containsExactly(9, 1, 3.5, 1.5, -0.5, Double.NaN)
    }

    @Test
    fun `Kotlin computes each value in its type, as kotlinc 2_4_21 does`() {
        // when
        val shown = KOTLIN_VALUES.map { (name, _) -> shown(value("typed.K.$name")) }

        // then
        assertThat(shown).containsExactlyElementsOf(KOTLIN_VALUES.map { it.second })
    }

    @Test
    fun `an expression the compiler computes no value of has none, and says why`() {
        // expect
        assertThat(PROBLEMS.map { (name, _) -> problem(name) }).containsExactlyElementsOf(PROBLEMS.map { it.second })
        assertThat(PROBLEMS.map { (name, _) -> value(name) }).containsOnlyNulls()
    }

    @Test
    fun `a constant is found by its name, its name in its object, or its qualified name`() {
        // expect
        assertThat(listOf("Limits.CODE", "Limits.TWICE", "example.Limits.CODE", "example.TEXT").map(::value))
            .containsExactly(3, 6, 3, "a1ctrue1.52b")
        assertThat(listOf("Holder.INNER", "Holder.Companion.INNER", "Holder.Deep.DEEPER").map(::value))
            .containsExactly(4, 4, 5)
        assertThat(evaluate("""arrayOf("a", OTHER)""")).isEqualTo(listOf("a", "b"))
        assertThat(constants.value(name("LOOSE"), SourceScope(unpackaged, emptyList())).value).isEqualTo(7)
    }

    @Test
    fun `a name that the sources declare twice, or out of scope, says so`() {
        // expect
        assertThat(listOf("SAME", "CLASH", "LOOSE", "Limits.NOWHERE", "IN_LIMITS").map(::problem)).containsExactly(
            "SAME is declared more than once, as example.SAME",
            "CLASH is declared more than once, as example.CLASH",
            "LOOSE is not in scope, though the sources declare LOOSE",
            null,
            "IN_LIMITS is not in scope, though the sources declare example.Limits.IN_LIMITS",
        )
        assertThat(problem("TWO_PROBLEMS"))
            .isEqualTo(
                "IN_LIMITS is not in scope, though the sources declare example.Limits.IN_LIMITS (in the value of example.TWO_PROBLEMS)",
            )
        assertThat(problem("USES_HIDDEN"))
            .isEqualTo(
                "HIDDEN is not in scope, though the sources declare example.Holder.Deep.HIDDEN (in the value of example.USES_HIDDEN)",
            )
    }

    @Test
    fun `a class that extends itself through another ends the search where it returns`() {
        // given
        val loop = SourceScope(example, example.classes.filter { it.name == "Loop" })

        // expect
        assertThat(constants.value(name("MAX"), loop).value).isNull()
    }

    @Test
    fun `an import of a class the sources do not declare brings nothing`() {
        // when
        val values =
            listOf(
                "MAX",
                "OTHER",
                "Lib.MAX",
            ).map { constants.value(name(it), SourceScope(imports, emptyList())) }

        // then
        assertThat(values.map { it.value }).containsOnlyNulls()
        assertThat(values.map { it.problem }).containsExactly(
            "MAX is not in scope, though the sources declare example.JavaLimits.MAX",
            "OTHER is not in scope, though the sources declare example.OTHER",
            null,
        )
    }

    @Test
    fun `an expression without a value has none`() {
        // expect
        assertThat(NO_VALUE.map { value(it) }).containsOnlyNulls()
    }

    /** Returns the value of the constant [name], read at the top level of the file of [CONSTANTS]. */
    private fun value(name: String): Any? = constants.value(name(name), SourceScope(example, emptyList())).value

    /** Returns why the constant [name] has no value, or null when it has a value or the reason is unknown. */
    private fun problem(name: String): String? = constants.value(name(name), SourceScope(example, emptyList())).problem

    private fun name(name: String): Expr = Expr.Name(name.split('.'), name)

    /** Returns the value of the Kotlin expression [source], written at the top level of the file of [CONSTANTS]. */
    private fun evaluate(source: String): Any? {
        val expr = KotlinParser(KotlinLexer(source).lex().tokens).template()
        return constants.value(expr, SourceScope(example, emptyList())).value
    }

    /** Returns [value] with its type, such as `Int 1`, to compare both in one line. */
    private fun shown(value: Any?): String = "${value?.let { it::class.simpleName }} $value"

    private fun file(source: String): SourceFile {
        val lexed = KotlinLexer(source.trimIndent()).lex()
        return KotlinParser(lexed.tokens, lexed.docs).file(Path.of("Constants.kt"))
    }

    private fun javaFile(source: String): SourceFile {
        val lexed = JavaLexer(source.trimIndent()).lex()
        return JavaParser(lexed.tokens, lexed.docs).file(Path.of("Constants.java"))
    }

    private companion object {
        val CONSTANTS =
            $$"""
            package example

            const val TEXT = "a" + 1 + 'c' + true + 1.5 + "${2}" + "${OTHER}"
            const val WHOLE = 7 / 2 * 3 - 1 % 2 + -4 + +5
            const val DECIMAL = 1.5 * 2 - 0.5 / 2 % 1 + -0.25 + +1
            const val MIXED = 1 + 0.5
            const val PLUS_ZERO = 1 + 0
            const val NEGATIVE = 0.5 - 1
            const val ARRAY = arrayOf("a", OTHER)
            const val ARRAY_INT: Int = arrayOf(1)
            const val NOT_INT: Int = 2L
            const val NOT_BYTE: Byte = 128
            const val NOT_CLASS: Limits = 1
            const val MINUS_UNKNOWN = -UNKNOWN
            const val MINUS_CHAR = -'A'
            const val CHAR_TIMES = 'a' * 2
            const val CHAR_PLUS_CHAR = 'a' + 'b'
            const val CHAR_TEXT = 'a' + "b"
            const val INT_CHAR = 1 + 'a'
            const val BY_ZERO = 1 / 0
            const val MOD_ZERO = 1.0 % 0
            const val NOT_TEXT = "a" - 1
            const val NO_TEXT = "a" + arrayOf(1)
            const val NOT_NUMBER = true + 1
            const val NOT_RIGHT = 1 + true
            const val NUMBER_TEXT = 1 + "a"
            const val NUMBER_MINUS_TEXT = 1 - "a"
            const val ARRAY_TEXT = arrayOf(1) + "a"
            const val MINUS_TEXT = -"a"
            const val CYCLE_A = CYCLE_B
            const val CYCLE_B = CYCLE_A
            const val CALL = name()
            const val CLASS = Thing::class
            const val UNKNOWN_ITEM = arrayOf(UNKNOWN)
            const val TEMPLATE_ARRAY = "${arrayOf(1)}"
            const val TEMPLATE_UNKNOWN = "${UNKNOWN}"
            const val NOT_SET: Int
            const val CLASH = 1
            const val SAME = 1
            const val USES_HIDDEN = HIDDEN
            const val TWO_PROBLEMS = IN_LIMITS + HIDDEN
            val NOT_CONST = 1

            object Limits {
                const val CODE = 3
                const val TWICE = CODE * 2
                const val IN_LIMITS = 1
            }

            open class Loop : Again()

            open class Again : Loop()

            class Holder {
                companion object {
                    const val INNER = 4
                }

                object Deep {
                    const val DEEPER = 5
                    const val HIDDEN = 9
                }

                class NotAnObject {
                    const val NOWHERE = 6
                }
            }
            """

        val OTHER =
            """
            package example

            const val OTHER = "b"
            const val CLASH = 2
            const val SAME = 1
            """

        val UNPACKAGED = "const val LOOSE = 7"

        val JAVA =
            """
            package example;

            final class JavaLimits {
                static final int MAX = 5;
                static final String NUMBER_TEXT = 1 + "a";
                static final Integer BOXED = 5;
                static final int[] ARRAY = {1, 2};
                static final String ARRAY_TEXT = {"x"} + "a";
                static final JavaInterface SOURCE_TYPE = MAX;
                static final byte BIG = 200;
                static final char NEGATIVE = -1;
                static final int LONG = 1L;
                static final int ZERO = 1 % 0;
                static final int NOT_BOOLEAN = true + 1;
                static int notFinal = 6;
                final int notStatic = 7;
            }

            interface JavaInterface {
                int IN_INTERFACE = 8;
            }
            """

        /** Constants that show how Kotlin types and computes constant expressions, verified with Kotlin 2.4.21. */
        val KOTLIN_TYPED =
            $$"""
            package typed

            object K {
                const val ONE = 1
                const val BY: Byte = -128
                const val OVERFLOW = 2147483647 + 1
                const val WIDENED: Long = 2147483647 + 1
                const val LEAST = -2147483648
                const val LEAST_GROUPED = -(2147483648)
                const val NEGATED_LEAST = -(-2147483648)
                const val HEX = 0xFFFFFFFF
                const val LEAST_HEX = -0x80000000
                const val PLUS_LONG = +2147483648
                const val MINUS_LONG = -5L
                const val SHORT: Short = -1
                const val SHORT_GROUPED: Short = -(1)
                const val CHAR_PLUS = 'A' + 1
                const val CHAR_MINUS = 'a' - 1
                const val CHARS = 'b' - 'a'
                const val CHAR_WRAPS = '\uFFFF' + 1
                const val FLOAT_TEXT = "${2f}"
                const val DOUBLE_TEXT = "a" + 1.0
                const val TENTHS = 0.1 + 0.2
                const val FLOAT_TENTHS = 0.1f + 0.2f
                const val DIVIDED = 7 / 2
                const val NEGATIVE_DIVIDED = -7 / 2
                const val REMAINDER = -7 % 3
                const val FLOAT_PLUS = 1.0f + 1
                const val LONG_PLUS = 1L + 1
                const val INT_LONG = 2147483647 + 1L
                const val LONG_MINUS = 1 - 2147483648
                const val LARGE = "${1e10}"
                const val SMALL = "${1e-3}"
                const val THIRD = "${1.0f / 3}"
                const val FLOAT_LARGE = "${123456789.0f}"
                const val INFINITE = 1.0 / 0
                const val FLOAT_INFINITE = 1.0f / 0
                const val NAN = 1.0 % 0
                const val NAN_TEXT = "${0.0 / 0}"
                const val NEGATIVE_ZERO = "${-0.0}"
                const val TIMES = 100_000 * 100_000
                const val NAMED = ONE * 2147483647 * 2
                const val BYTES = BY + BY
                const val NEGATED_BYTE = -BY
                const val TEXT_CHAR = "x" + 'c'
                const val CHAR_TEMPLATE = "${'c' + 1}"
                const val CHARS_TEMPLATE = "${'a' - 'b'}"
                const val WIDENED_NEGATION: Long = -(2147483647 + 1) * 2
            }
            """

        /** The value of each constant of [KOTLIN_TYPED] with its type, as kotlinc 2.4.21 compiles it. */
        val KOTLIN_VALUES =
            listOf(
                "ONE" to "Int 1",
                "BY" to "Byte -128",
                "OVERFLOW" to "Int -2147483648",
                "WIDENED" to "Long -2147483648",
                "LEAST" to "Int -2147483648",
                "LEAST_GROUPED" to "Int -2147483648",
                "NEGATED_LEAST" to "Long 2147483648",
                "HEX" to "Long 4294967295",
                "LEAST_HEX" to "Int -2147483648",
                "PLUS_LONG" to "Long 2147483648",
                "MINUS_LONG" to "Long -5",
                "SHORT" to "Short -1",
                "SHORT_GROUPED" to "Short -1",
                "CHAR_PLUS" to "Char B",
                "CHAR_MINUS" to "Char `",
                "CHARS" to "Int 1",
                "CHAR_WRAPS" to "Char \u0000",
                "FLOAT_TEXT" to "String 2.0",
                "DOUBLE_TEXT" to "String a1.0",
                "TENTHS" to "Double 0.30000000000000004",
                "FLOAT_TENTHS" to "Float 0.3",
                "DIVIDED" to "Int 3",
                "NEGATIVE_DIVIDED" to "Int -3",
                "REMAINDER" to "Int -1",
                "FLOAT_PLUS" to "Float 2.0",
                "LONG_PLUS" to "Long 2",
                "INT_LONG" to "Long 2147483648",
                "LONG_MINUS" to "Long -2147483647",
                "LARGE" to "String 1.0E10",
                "SMALL" to "String 0.001",
                "THIRD" to "String 0.33333334",
                "FLOAT_LARGE" to "String 1.2345679E8",
                "INFINITE" to "Double Infinity",
                "FLOAT_INFINITE" to "Float Infinity",
                "NAN" to "Double NaN",
                "NAN_TEXT" to "String NaN",
                "NEGATIVE_ZERO" to "String -0.0",
                "TIMES" to "Int 1410065408",
                "NAMED" to "Int -2",
                "BYTES" to "Int -256",
                "NEGATED_BYTE" to "Int 128",
                "TEXT_CHAR" to "String xc",
                "CHAR_TEMPLATE" to "String d",
                "CHARS_TEMPLATE" to "String -1",
                "WIDENED_NEGATION" to "Long 0",
            )

        /** Constants the compiler refuses, each with the reason the export gives for its missing value. */
        val PROBLEMS =
            listOf(
                "BY_ZERO" to "1/0 divides by zero (in the value of example.BY_ZERO)",
                "NUMBER_TEXT" to "Kotlin computes no value of 1+\"a\" (in the value of example.NUMBER_TEXT)",
                "MINUS_CHAR" to "Kotlin computes no value of -'A' (in the value of example.MINUS_CHAR)",
                "CHAR_TIMES" to "Kotlin computes no value of 'a'*2 (in the value of example.CHAR_TIMES)",
                "CHAR_PLUS_CHAR" to "Kotlin computes no value of 'a'+'b' (in the value of example.CHAR_PLUS_CHAR)",
                "CHAR_TEXT" to "Kotlin computes no value of 'a'+\"b\" (in the value of example.CHAR_TEXT)",
                "INT_CHAR" to "Kotlin computes no value of 1+'a' (in the value of example.INT_CHAR)",
                "NOT_INT" to "example.NOT_INT is declared Int, which does not hold the Long 2",
                "NOT_BYTE" to "example.NOT_BYTE is declared Byte, which does not hold the Int 128",
                "NOT_CLASS" to "example.NOT_CLASS is no constant: a constant is of a primitive type or String",
                "ARRAY" to "example.ARRAY is no constant: a constant is of a primitive type or String",
                "ARRAY_INT" to "example.ARRAY_INT is declared Int, which does not hold an array",
                "JavaLimits.BOXED" to
                    "example.JavaLimits.BOXED is no constant: a constant is of a primitive type or String",
                "JavaLimits.ARRAY" to
                    "example.JavaLimits.ARRAY is no constant: a constant is of a primitive type or String",
                "JavaLimits.SOURCE_TYPE" to
                    "example.JavaLimits.SOURCE_TYPE is no constant: a constant is of a primitive type or String",
                "JavaLimits.BIG" to "example.JavaLimits.BIG is declared byte, which does not hold the int 200",
                "JavaLimits.NEGATIVE" to "example.JavaLimits.NEGATIVE is declared char, which does not hold the int -1",
                "JavaLimits.LONG" to "example.JavaLimits.LONG is declared int, which does not hold the long 1",
                "JavaLimits.ZERO" to "1%0 divides by zero (in the value of example.JavaLimits.ZERO)",
                "JavaLimits.NOT_BOOLEAN" to
                    "Java computes no value of true+1 (in the value of example.JavaLimits.NOT_BOOLEAN)",
                "JavaLimits.ARRAY_TEXT" to
                    "Java computes no value of {\"x\"}+\"a\" (in the value of example.JavaLimits.ARRAY_TEXT)",
            )

        /** A Java file that imports classes and packages of a library, which the sources do not declare. */
        val JAVA_IMPORTS =
            """
            package imports;

            import static org.lib.Limits.MAX;
            import static org.lib.Other.*;
            import org.lib.*;
            """

        /** Names that have no value. */
        val NO_VALUE =
            listOf(
                "BY_ZERO",
                "ARRAY",
                "NOT_TEXT",
                "NO_TEXT",
                "NOT_NUMBER",
                "NOT_RIGHT",
                "NUMBER_MINUS_TEXT",
                "ARRAY_TEXT",
                "MINUS_TEXT",
                "CYCLE_A",
                "CALL",
                "CLASS",
                "UNKNOWN_ITEM",
                "TEMPLATE_ARRAY",
                "TEMPLATE_UNKNOWN",
                "MINUS_UNKNOWN",
                "NOT_SET",
                "CLASH",
                "NOT_CONST",
                "Holder.NotAnObject.NOWHERE",
                "UNKNOWN",
                "SAME",
                "LOOSE",
                "Holder.Missing.DEEPER",
            )
    }
}
