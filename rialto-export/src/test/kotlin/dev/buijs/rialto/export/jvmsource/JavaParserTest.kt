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

package dev.buijs.rialto.export.jvmsource

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Path

/**
 * Tests that [JavaParser] follows the grammar of Java declarations, for the parts that the exporter reads
 * (docs/annotations.md).
 */
class JavaParserTest {
    @Test
    fun `a file reads its package, its imports and its declarations`() {
        // when
        val file = file(FILE)

        // then
        assertThat(file.language).isEqualTo(SourceLanguage.JAVA)
        assertThat(file.packageName).isEqualTo("a.b")
        assertThat(file.imports)
            .containsExactly(
                Import("a.b.C"),
                Import("a.b", all = true),
                Import("a.b.C.MAX", static = true),
                Import("a.b.C", all = true, static = true),
                Import("module.Thing"),
            )
        assertThat(file.modules).containsExactly("java.base")
        assertThat(file.classes.map { "${it.kind} ${it.name} ${it.modifiers} ${it.supertypes}" })
            .containsExactly(
                "RECORD Thing [public, final] [Named, a.b.Other<String>]",
                "INTERFACE Shape [sealed] []",
                "CLASS Circle [non-sealed] [Base<Circle>, Shape]",
                "CLASS Color [enum] []",
                "INTERFACE Marker [annotation] []",
            )
        assertThat(file.properties).isEmpty()
    }

    @Test
    fun `a file without a package declaration reads in the unnamed package, also with an annotated class first`() {
        // when
        val file = file("@Entity\nrecord A() {}")

        // then
        assertThat(file.packageName).isEmpty()
        assertThat(file.classes.map { "${it.name} ${it.line} ${it.annotations.map(Annotation::name)}" })
            .containsExactly("A 2 [Entity]")
    }

    @Test
    fun `a module declaration and the members of a compact source file declare no class`() {
        // expect
        assertThat(file("open module a.b {\n    requires c;\n}\nmodule c { }").classes).isEmpty()
        assertThat(file("module.Type field;\nvoid main() { }").classes).isEmpty()
    }

    @Test
    fun `a record header reads its documentation, annotations, components and supertypes`() {
        // when
        val box = file(HEADER).classes.single()

        // then
        assertThat("${box.kind} ${box.name} ${box.line} ${box.modifiers}").isEqualTo("RECORD Box 7 [public]")
        assertThat(box.doc).startsWith("/**").contains("@param code the code")
        assertThat(box.annotations.map { annotation -> annotation.name + annotation.arguments.map(::show) })
            .containsExactly("ValueObject[]", "Entity[aggregateRoot=Boolean true]", "a.b.Length[value=int 3]")
        val parameters = box.constructor.orEmpty()
        assertThat(parameters.map { "${it.name}: ${it.type} ${it.annotations.map(Annotation::name)}" })
            .containsExactly(
                "code: String [Length]",
                "count: int []",
                "bytes: byte[] []",
                "names: List<String?> []",
                "numbers: Map<String,Number> []",
                "any: List<*> []",
                "lower: List<Integer> []",
                "qualified: java.util.List<String>? []",
                "maybe: Integer? [Nullable]",
                "nested: Outer.Inner<String>.Leaf<Integer> []",
                "annotatedArray: String[]? []",
                "rest: String[]? []",
            )
        assertThat(parameters.map { it.line }).containsExactlyElementsOf(8..19)
        assertThat(box.supertypes.map(TypeRef::toString)).containsExactly("Comparable<Box<T>>", "Serializable")
        assertThat(box.typeParameters).containsExactly("T", "U", "V")
    }

    @Test
    fun `a body reads its classes, enum constants and constants, and reads past the rest`() {
        // when
        val body = file(BODY).classes.single()

        // then
        assertThat(body.properties.map { "${it.name} ${it.modifiers} ${show(it.initializer)}" })
            .containsExactly(
                "MAX [static, final, const] int 10",
                "MIN [static, final, const] -(int 1)",
                "NAME [public, static, final, const] (String n + name MAX)",
                "LIST [static, final, const] array int 1, int 2",
                "wire [public] String w",
                "computed [] none",
                "twice [] none",
                "missing [] none",
                "notOnly [] other compute()",
                "legacy [] null null",
                "generic [] other List.<T>of()",
                "first [static] null null",
                "legacyAnnotated [] null null",
                "ENTRIES [static, final, const] other new Map.Entry<?,?>[3]",
                "CHECK [static, final, const] other O instanceof Map<?,?>",
                "ANNOTATED [static, final, const] other new ArrayList<java.lang.@Size(max=1)String>()",
                "TERNARY [static, final, const] other MAX<MIN?1:2",
            )
        assertThat(body.classes.map { "${it.kind} ${it.name} ${it.modifiers} ${it.entries}" })
            .containsExactly(
                "INTERFACE Constants [] []",
                "INTERFACE Ann [annotation] []",
                "CLASS E [enum] [A, B, C]",
                "CLASS Empty [enum] []",
                "CLASS Trailing [enum] [A]",
                "CLASS Semi [enum] []",
                "RECORD R [] []",
                "CLASS Nested [static] []",
            )
        assertThat(body.classes.map { it.properties.joinToString(" ", transform = PropertyDecl::name) })
            .containsExactly("A B", "", "", "", "", "X", "Z", "")
        assertThat(
            body.classes
                .first()
                .properties
                .map { "${it.modifiers} ${show(it.initializer)}" },
        ).containsExactly("[const] int 1", "[const] String b")
        assertThat(body.properties.map { "${it.name}: ${it.type}" })
            .containsExactly(
                "MAX: int",
                "MIN: int",
                "NAME: String",
                "LIST: int[]",
                "wire: String",
                "computed: String",
                "twice: String",
                "missing: String",
                "notOnly: String",
                "legacy: int[]",
                "generic: List<T>",
                "first: T?",
                "legacyAnnotated: int[]",
                "ENTRIES: Map.Entry[]<*,*>",
                "CHECK: boolean",
                "ANNOTATED: List<String>",
                "TERNARY: int",
            )
        assertThat(body.classes[6].constructor?.map { "${it.name}: ${it.type}" }).containsExactly("a: int")
    }

    @Test
    fun `an argument reads as a literal, a name, a class literal, an array or arithmetic, and else as other`() {
        // when
        val arguments =
            file(ARGUMENTS)
                .classes
                .single()
                .annotations
                .single()
                .arguments

        // then
        assertThat(arguments.map(::show)).containsExactlyElementsOf(SHOWN_ARGUMENTS)
    }

    @Test
    fun `what does not read is reported with the declaration it is in, at its line`() {
        // expect
        assertThat(FAILURES.keys.map(::failure)).containsExactlyElementsOf(FAILURES.values)
    }

    private fun file(source: String): SourceFile {
        val lexed = JavaLexer(source.trimIndent()).lex()
        return JavaParser(lexed.tokens, lexed.docs).file(Path.of("Test.java"))
    }

    /** Returns the line and message of the failure to read [source], or `no failure`. */
    private fun failure(source: String): String =
        try {
            file(source)
            "no failure"
        } catch (e: SourceSyntaxException) {
            "${e.line} ${e.message}"
        }

    private fun show(argument: Argument): String = (argument.name?.let { "$it=" } ?: "") + show(argument.value)

    /**
     * Returns the class name of a literal [value], in lower case for a number, such as `int`. Returns null for a null
     * value.
     */
    private fun literal(value: Any?): String? =
        if (value is Number) value::class.simpleName?.lowercase() else value?.javaClass?.simpleName

    /** Returns the form and value of [expr] as one line of text, so that a test can compare it. */
    private fun show(expr: Expr?): String =
        when (expr) {
            null -> "none"
            is Expr.Literal -> "${literal(expr.value)} ${expr.value}"
            is Expr.Template -> "template " + expr.parts.joinToString(", ", transform = ::show)
            is Expr.Name -> "name ${expr.text}"
            is Expr.ClassLiteral -> "class ${expr.path.joinToString(".")}"
            is Expr.Array -> "array " + expr.items.joinToString(", ", transform = ::show)
            is Expr.Unary -> "${expr.operator}(${show(expr.operand)})"
            is Expr.Binary -> "(${show(expr.left)} ${expr.operator} ${show(expr.right)})"
            is Expr.Other -> "other ${expr.text}"
        }

    private companion object {
        val FILE =
            """
            @Deprecated
            package a.b;

            import a.b.C;
            import a.b.*;
            import static a.b.C.MAX;
            import static a.b.C.*;
            import module java.base;
            import module.Thing;

            @Entity(aggregateRoot = true)
            public final record Thing(String id) implements Named, a.b.Other<String> {
            }

            sealed interface Shape permits Circle, Square {}

            non-sealed class Circle extends Base<Circle> implements Shape {}

            enum Color { RED, GREEN }

            @interface Marker { String value() default ""; }
            ;
            """

        val HEADER =
            """
            /**
             * A box.
             *
             * @param code the code
             */
            @ValueObject @Entity(aggregateRoot = true) @a.b.Length(3)
            public record Box<@A(1) T extends Comparable<T> & Serializable, U, V extends U>(
                @Length(maxLength = 3) String code,
                int count,
                byte[] bytes,
                List<@Nullable String> names,
                Map<String, ? extends Number> numbers,
                List<?> any,
                List<? super Integer> lower,
                java.util.@Nullable List<String> qualified,
                @Nullable Integer maybe,
                Outer.Inner<String>.Leaf<Integer> nested,
                String @Nullable [] annotatedArray,
                String @Nullable ... rest
            ) implements Comparable<Box<T>>, Serializable {
            }
            """

        val BODY =
            """
            class Body {
                static final int MAX = 10, MIN = -1;
                public static final String NAME = "n" + MAX;
                static final int LIST[] = {1, 2};
                final int notStatic = 1;
                static int notFinal = 2;
                static final int UNSET;
                non plain;
                static { UNSET = 3; }
                { }
                ;
                Body() { this(1); }
                <T> Body(T t) throws Exception { }
                record() { }
                public String wire() { return "w"; }
                String computed() { var x = 1; return "c"; }
                String withParams(int a) { return "p"; }
                String twice() { return "a"; foo(); }
                String missing() { return "m" }
                String notOnly() { return compute(); }
                abstract String abstractOne();
                int legacy()[] { return null; }
                <T> List<T> generic() { return List.<T>of(); }
                static <T> @Nullable T first() { return null; }
                int legacyAnnotated() @Size [] { return null; }
                int annotated @Size [] = null, other;
                final Map<String, String> instance = new HashMap<@Size(max = 1) String, String>(), more = Map.of();
                static final Map.Entry<?, ?>[] ENTRIES = new Map.Entry<?, ?>[3];
                static final boolean CHECK = O instanceof Map<?, ?>;
                static final List<String> ANNOTATED = new ArrayList<java.lang.@Size(max = 1) String>();
                static final int TERNARY = MAX < MIN ? 1 : 2;
                void throwing() throws IOException, RuntimeException { }
                interface Constants { int A = 1; String B = "b"; }
                @interface Ann {
                    String value() default "x";
                    String[] list() default {"a", "b"};
                    Class<?> type() default Object.class;
                }
                enum E {
                    @Deprecated A, B(1), C { void x() {} };
                    private final int v;
                    E() { this(0); }
                    E(int v) { this.v = v; }
                }
                enum Empty { }
                enum Trailing { A, }
                enum Semi { ; static final int X = 1; }
                record R(int a) {
                    R { if (a < 0) throw new IllegalArgumentException(); }
                    static final int Z = 0;
                }
                static class Nested<T> extends Base<T> { }
            }
            """

        val ARGUMENTS =
            """
            @Rules(
                text = "a" + "b", number = 1 + 2 * 3 - 4 / 2 % 1, negative = -5, positive = +5, grouped = (1 + 2) * 3,
                decimal = 1.5, exponent = 1e3, floatSuffix = 2f, doubleSuffix = 3.5d, hexFloat = 0x1.8p1,
                hex = 0xFF, hexAll = 0xFFFFFFFF, hexLong = 0xFFFFFFFFFFFFFFFFL, octal = 017, zero = 0, binary = 0b101,
                underscored = 1_000L, tooLong = 9223372036854775808, badOctal = 09, badHex = 0x, badDecimal = 1e,
                wideHex = 0x1FFFFFFFF, hexNoExponent = 0x1.8, badHexFloat = 0x.p1,
                least = -2147483648, leastLong = -9_223_372_036_854_775_808L, beyond = 2147483648,
                notLeast = +2147483648, minusLong = -9223372036854775808, huge = 1e40f, tiny = 1e-50f,
                hugeDouble = 1e400, subnormal = 1e-320, zeroFloat = 0f, zeroHex = 0x0p0, tinyHex = 0x1p-2000,
                character = 'c', yes = true, no = false, nothing = null,
                name = MAX, qualified = a.b.C.MAX, type = Shipment.class, qualifiedType = a.b.Shipment.class,
                primitive = int.class, array = {"a", "b",}, empty = {}, nested = @C(1), annotations = {@C(1)},
                call = foo(1, 2), qualifiedCall = a.b(), ternary = a ? b : c, cast = (int) 1.5, emptyParens = (),
                pair = (1, 2), newArray = new int[] {1}, generic = List.<String>of(),
                creation = new HashMap<String, Integer>(), comparison = a < b, chained = a < b > c,
                lessThanNumber = a < 1, shift = 1 << 2, dangling = 1 +, badSign = -foo(), arrayBad = {1 ? 2 : 3}, MAX
            )
            class A {}
            """

        val SHOWN_ARGUMENTS =
            listOf(
                "text=(String a + String b)",
                "number=((int 1 + (int 2 * int 3)) - ((int 4 / int 2) % int 1))",
                "negative=-(int 5)",
                "positive=+(int 5)",
                "grouped=((int 1 + int 2) * int 3)",
                "decimal=double 1.5",
                "exponent=double 1000.0",
                "floatSuffix=float 2.0",
                "doubleSuffix=double 3.5",
                "hexFloat=double 3.0",
                "hex=int 255",
                "hexAll=int -1",
                "hexLong=long -1",
                "octal=int 15",
                "zero=int 0",
                "binary=int 5",
                "underscored=long 1000",
                "tooLong=other 9223372036854775808",
                "badOctal=other 09",
                "badHex=other 0x",
                "badDecimal=other 1e",
                "wideHex=other 0x1FFFFFFFF",
                "hexNoExponent=other 0x1.8",
                "badHexFloat=other 0x.p1",
                "least=int -2147483648",
                "leastLong=long -9223372036854775808",
                "beyond=other 2147483648",
                "notLeast=other +2147483648",
                "minusLong=other -9223372036854775808",
                "huge=other 1e40f",
                "tiny=other 1e-50f",
                "hugeDouble=other 1e400",
                "subnormal=double 1.0E-320",
                "zeroFloat=float 0.0",
                "zeroHex=double 0.0",
                "tinyHex=other 0x1p-2000",
                "character=Character c",
                "yes=Boolean true",
                "no=Boolean false",
                "nothing=null null",
                "name=name MAX",
                "qualified=name a.b.C.MAX",
                "type=class Shipment",
                "qualifiedType=class a.b.Shipment",
                "primitive=class int",
                "array=array String a, String b",
                "empty=array ",
                "nested=other @C(1)",
                "annotations=other {@C(1)}",
                "call=other foo(1,2)",
                "qualifiedCall=other a.b()",
                "ternary=other a?b:c",
                "cast=other (int)1.5",
                "emptyParens=other ()",
                "pair=other (1,2)",
                "newArray=other new int[]{1}",
                "generic=other List.<String>of()",
                "creation=other new HashMap<String,Integer>()",
                "comparison=other a<b",
                "chained=other a<b>c",
                "lessThanNumber=other a<1",
                "shift=other 1<<2",
                "dangling=other 1+",
                "badSign=other -foo()",
                "arrayBad=other {1?2:3}",
                "value=name MAX",
            )

        /** Sources that cannot be read, each with the line and message of the failure. */
        val FAILURES =
            linkedMapOf(
                "class" to "1 a name expected, but the file ends",
                "class 1" to "1 a name expected, but found '1'",
                "}" to "1 a declaration expected, but found '}'",
                "\uFEFFclass A {}" to "1 a declaration expected, but found U+FEFF",
                "class A {} \u001A class B {}" to "1 a declaration expected, but found U+001A",
                "class A {} \uD83D\uDE00" to "1 a declaration expected, but found '\uD83D\uDE00'",
                "@Entity\n" to "1 a declaration expected, but the file ends",
                "package a.b" to "1 ';' expected, but the file ends",
                "import" to "1 a name expected, but the file ends",
                "import a.b" to "1 ';' expected, but the file ends",
                "import a.;" to "1 '*' expected, but found ';'",
                "module a.b" to "1 '{' expected, but the file ends",
                "open module a.b {" to "1 '}' expected, but the file ends",
                "class A" to "1 A: '{' expected, but the file ends",
                "class A {" to "1 A: '}' expected, but the file ends",
                "class A<T" to "1 A: '>' expected, but the file ends",
                "class A<" to "1 A: a type parameter expected, but the file ends",
                "class A { <T" to "1 A: '>' expected, but the file ends",
                "class A<1> {}" to "1 A: a type parameter expected, but found '1'",
                "class A<T U> {}" to "1 A: '>' expected, but found 'U'",
                "class A<T extends> {}" to "1 A: a type expected, but found '>'",
                "class A<T extends B &> {}" to "1 A: a type expected, but found '>'",
                "class A extends {}" to "1 A: a type expected, but found '{'",
                "record A {}" to "1 A: '(' expected, but found '{'",
                "record A(int a]" to "1 A: ')' expected, but found ']'",
                "record A(int a" to "1 A: ')' expected, but the file ends",
                "record A(int) {}" to "1 A: a component name expected, but found ')'",
                "class A {\n    int x = 1\n}" to "3 A: ';' expected, but found '}'",
                "class A {\n    int x, ;\n}" to "2 A: a field name expected, but found ';'",
                "class A { static final boolean X = a < b" to "1 A: ';' expected, but the file ends",
                "class A { List<String x; }" to "1 A: '>' expected, but found 'x'",
                "class A { List<> x; }" to "1 A: a type expected, but found '>'",
                "class A { int[1] x; }" to "1 A: a name expected, but found '['",
                "class A { A }" to "1 A: a name expected, but found '}'",
                "class A { non-final int x; }" to "1 A: a name expected, but found '-'",
                "class A {\n    void f() { ( ] }\n}" to "2 A: ')' expected, but found ']'",
                "class A {\n    void f() {\n        (" to "3 A: ')' expected, but the file ends",
                "class A {\n    void f() x\n}" to "2 A: '{' or ';' expected, but found 'x'",
                "class A { int f()[ }" to "1 A: '{' or ';' expected, but found '['",
                "class A { void f() throws {} }" to "1 A: a type expected, but found '{'",
                "class A {\n    A() x\n}" to "2 A: '{' expected, but found 'x'",
                "@interface A { String v() default 1 }" to "1 A: ';' expected, but found '}'",
                "enum E { A B }" to "1 E: ',', ';' or '}' expected, but found 'B'",
                "enum E { A(1 }" to "1 E: ')' expected, but found '}'",
                "class A {\n    class B {\n        int x\n    }\n}" to "4 B: ';' expected, but found '}'",
                "class A { x" to "1 A: a name expected, but the file ends",
                "class A { List<?" to "1 A: '>' expected, but the file ends",
                "class A { static final int X = 1" to "1 A: ';' expected, but the file ends",
                "class A { int x = new B<C, D>() {" to "1 A: '}' expected, but the file ends",
                "class A { int x = 1" to "1 A: ';' expected, but the file ends",
                "class A { static final int X = -" to "1 A: ';' expected, but the file ends",
                "class A { static final int X = a." to "1 A: ';' expected, but the file ends",
                "class A { static final int[] X = {1," to "1 A: '}' expected, but the file ends",
            )
    }
}
