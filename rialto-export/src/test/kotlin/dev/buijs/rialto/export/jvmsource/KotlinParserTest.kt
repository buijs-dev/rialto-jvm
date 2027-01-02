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
 * Tests that [KotlinParser] follows the grammar of Kotlin declarations, for the parts that the exporter reads
 * (docs/annotations.md).
 */
class KotlinParserTest {
    @Test
    fun `a file reads its package, its imports and its declarations`() {
        // when
        val file = file(FILE)

        // then
        assertThat(file.packageName).isEqualTo("a.b")
        assertThat(file.imports).containsExactly(Import("a.b.C"), Import("a.b.D", "E"), Import("a.b", all = true))
        assertThat(file.classes.map { "${it.kind} ${it.name} ${it.modifiers}" })
            .containsExactly(
                "CLASS Later [data]",
                "INTERFACE Callback [fun]",
                "CLASS Mixed [internal]",
                "OBJECT Holder []",
            )
        assertThat(
            file.classes
                .first()
                .constructor
                ?.map { "${it.name}: ${it.type}" },
        ).containsExactly("a: String")
        assertThat(file.properties.map { "${it.name} ${it.modifiers} ${show(it.initializer)}" })
            .containsExactly(
                "TOP [const] (int 1 + int 2)",
                "total [] int 0",
                "size2 [] int 1",
                "counter [] int 0",
                "lazyValue [] none",
                "a [] int 1",
                "b [] int 2",
                "last [] none",
            )
    }

    @Test
    fun `a class header reads its annotations, constructor, supertypes and constraints`() {
        // when
        val box = file(HEADER).classes.single()

        // then
        assertThat(
            "${box.kind} ${box.name} ${box.modifiers} ${box.doc}",
        ).isEqualTo("CLASS Box [public, data] /** A box. */")
        assertThat(box.annotations.map { annotation -> annotation.name + annotation.arguments.map(::show) })
            .containsExactly("Value[]", "Entity[aggregateRoot=Boolean true]")
        val parameters = box.constructor.orEmpty()
        assertThat(parameters.map { "${it.name}: ${it.type} ${it.annotations.map(Annotation::name)}" })
            .containsExactly(
                "code: String [Length]",
                "items: Int []",
                "fn: (Int,String)->Unit []",
                "maybe: (Int)->String? []",
                "star: List<*> []",
                "variance: Map<String,Number> []",
                "receiver: String.(Int)->Unit []",
                "nested: Outer.Inner<Int>.Leaf? []",
                "annotated: Int? [Suppress]",
                "plain: Int []",
                "paren: Int []",
                "outs: Box<out> []",
                "trailing: Map<String,Int> []",
                "scoped: ()->Unit []",
                "context: context []",
                "nullableReceiver: Int?.(String)->Unit []",
                "definite: T []",
                "later: List<String>? []",
                "split: String [Length]",
            )
        assertThat(
            parameters
                .last()
                .annotations
                .single()
                .arguments
                .map(::show),
        ).containsExactly("maxLength=int 3")
        assertThat(parameters.filter { it.vararg }.map { it.name }).containsExactly("items")
        assertThat(parameters.filterNot { it.property }.map { it.name }).containsExactly("plain")
        assertThat(box.supertypes.map(TypeRef::toString)).containsExactly("Base<T>", "Iface", "Other")
        assertThat(box.typeParameters).containsExactly("T")
    }

    @Test
    fun `a class reads the names of its type parameters, and a file and a body their type aliases`() {
        // when
        val file = file(GENERICS)

        // then
        assertThat(file.aliases).containsExactly(AliasDecl("Names"), AliasDecl("Code", private = true))
        assertThat(file.classes.map { "${it.name} ${it.typeParameters} ${it.aliases}" })
            .containsExactly(
                "Plain [] []",
                "Three [A, B, C] [AliasDecl(name=Left, private=false), AliasDecl(name=Right, private=true)]",
                "Source [T] []",
                "Soft [out] []",
            )
        assertThat(file.classes[1].classes.map { "${it.name} ${it.typeParameters} ${it.aliases}" })
            .containsExactly("In [D] []", "Companion [] [AliasDecl(name=Tag, private=false)]")
    }

    @Test
    fun `a primary constructor may start at a later line, with its modifiers and annotations`() {
        // when
        val file = file(LATER_CONSTRUCTORS)

        // then
        assertThat(
            file.classes.map { "${it.name}(${it.constructor?.joinToString { p -> p.name }}) ${it.supertypes}" },
        ).containsExactly(
            "Modifier(a) [S]",
            "Annotated(b) [S]",
            "Bare(c) [S]",
            "Split(d) []",
            "Without(null) []",
            "Next(null) []",
            "Outer(e) []",
        )
        assertThat(file.properties.map { it.name }).containsExactly("next")
        assertThat(
            file.classes
                .last()
                .classes
                .map { "${it.name} ${it.constructor}" },
        ).containsExactly("Nested null")
    }

    @Test
    fun `a delegate in a class header is any expression, up to the body or the next supertype`() {
        // when
        val file = file(DELEGATES)

        // then
        assertThat(file.classes.map { "${it.name} ${it.supertypes} ${it.properties.map(PropertyDecl::name)}" })
            .containsExactly(
                "Call [MutableMap<String,Int>, S] []",
                "Grouped [I] [v]",
                "Member [I, S] [v]",
                "NextLine [I, S] [v]",
                "Chain [I] []",
                "Operators [I] [v]",
                "Bound [I] []",
                "Anonymous [I, S] [v]",
                "Bare [I] [v]",
                "Branches [I] [v]",
                "Blocks [I] [v]",
                "Cases [I] [v]",
                "Subjectless [I] [v]",
                "Guarded [I] [v]",
                "Last [I] []",
            )
        assertThat(file.properties.map { it.name }).containsExactly("after", "end")
    }

    @Test
    fun `the name of a declaration may follow annotations and any receiver, over as many lines as they take`() {
        // when
        val file = file(HEADERS)

        // then
        assertThat(file.properties.map { "${it.name}: ${it.type}" })
            .containsExactly(
                "a: Int",
                "b: T?",
                "c: Int",
                "d: Int",
                "e: Int",
                "f: Int",
                "g: null",
                "end: null",
            )
        assertThat(file.classes.map { "${it.name} ${it.typeParameters}" })
            .containsExactly("Generic [T]", "Single []", "Holder []")
        assertThat(
            file.classes
                .last()
                .classes
                .map { it.name },
        ).containsExactly("Companion")
        assertThat(file.aliases).containsExactly(AliasDecl("Alias"))
    }

    @Test
    fun `an initializer may hold an annotation, an object or a function over several lines`() {
        // when
        val file = file(INITIALIZERS)

        // then
        assertThat(file.properties.joinToString(" ") { it.name }).isEqualTo("a b c d e f g h i j end")
        assertThat(file.properties.map { it.initializer }).doesNotContainNull()
    }

    @Test
    fun `a type may go on at the next line, and ends where the next declaration starts`() {
        // when
        val file = file(TYPES_OVER_LINES)

        // then
        assertThat(file.properties.map { "${it.name}: ${it.type} ${show(it.initializer)}" })
            .containsExactly(
                "a: Int int 1",
                "b: (Int,List<Int>)->Unit none",
                "c: kotlin.Int? none",
                "d: Int.(Int)->Unit none",
                "e: Int int 2",
                "f: String int 3",
                "g: null other x as Int",
                "h: Outer<Int>.Inner none",
            )
        assertThat(file.classes.map { it.name }).containsExactly("Last")
    }

    @Test
    fun `a variance goes before any type argument, also on a line of its own`() {
        // when
        val file = file(VARIANCES)

        // then
        assertThat(file.properties.map { "${it.name}: ${it.type}" })
            .containsExactly(
                "a: List<(Int)->Unit>",
                "b: List<String>",
                "c: List<String>",
                "d: Comparable<String>?",
                "e: List<(Int)->Unit>",
                "f: Map<out,in>",
            )
        assertThat(file.classes.map { "${it.name}: ${it.typeParameters}" })
            .containsExactly("Bound: [out]", "A: [T, U, V, out]")
    }

    @Test
    fun `an annotation before a type takes the parentheses after it, unless they are of a function type`() {
        // when
        val parameters =
            file(ANNOTATED_TYPES)
                .classes
                .single()
                .constructor
                .orEmpty()

        // then
        assertThat(parameters.map { "${it.name}: ${it.type}" })
            .containsExactly(
                "a: ()->Unit",
                "b: (Int,String)->Unit",
                "c: ()->Unit",
                "d: (Int)->Unit?",
                "e: ()->Unit",
                "f: Int",
                "g: Int",
                "h: (Int)->Unit",
                "i: List<()->Unit>",
                "j: ()->Unit",
                "k: Int",
                "l: Int.()->Unit",
                "m: (Int)->Unit.()->Unit",
            )
    }

    @Test
    fun `a class without documentation takes none from its constructor or its body, whose own it keeps`() {
        // when
        val plain = file(UNDOCUMENTED).classes.single()

        // then
        assertThat(plain.doc).isNull()
        assertThat(plain.constructor?.single()?.doc).isEqualTo("/** The code. */")
        assertThat(plain.classes.map { "${it.name} ${it.doc}" }).containsExactly("Nested /** A nested class. */")
    }

    @Test
    fun `a body reads its classes, entries and properties, and reads past the rest`() {
        // when
        val body = file(BODY).classes.single()

        // then
        assertThat(body.classes.map { "${it.name} ${it.modifiers} ${it.entries}" })
            .containsExactly(
                "Companion [companion] []",
                "Named [] []",
                "In [private, inner] []",
                "E [enum] [A, B, C]",
                "Empty [enum] []",
                "Members [enum] []",
            )
        assertThat(body.properties.map { "${it.name} ${show(it.initializer)}" })
            .containsExactly(
                "wire String w",
                "other other {return 1}",
                "x int 1",
                "y int 2",
                "z int 3",
                "typed int 4",
                "backed none",
            )
        assertThat(
            body.classes
                .first()
                .properties
                .map { "${it.name} ${it.modifiers} ${show(it.initializer)}" },
        ).containsExactly("MAX [const] int 10")
        assertThat(body.properties.map { "${it.name}: ${it.type}" })
            .containsExactly(
                "wire: String",
                "other: null",
                "x: null",
                "y: null",
                "z: Int",
                "typed: null",
                "backed: List<Int>",
            )
        assertThat(
            body.classes
                .last()
                .properties
                .map { it.name },
        ).containsExactly("v")
        assertThat(body.withNested().map { it.name })
            .containsExactly("Body", "Companion", "Named", "In", "E", "Empty", "Members")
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
    fun `an initializer ends at the line break that ends its statement`() {
        // when
        val properties = file(STATEMENTS).properties

        // then
        assertThat(properties.map { "${it.name} ${show(it.initializer)}" }).containsExactlyElementsOf(SHOWN_STATEMENTS)
    }

    @Test
    fun `a default value is read past, also with commas in type arguments and comparisons`() {
        // when
        val parameters =
            file(DEFAULTS)
                .classes
                .single()
                .constructor
                .orEmpty()

        // then
        assertThat(parameters.map { "${it.name}: ${it.type}" })
            .containsExactly(
                "a: Int",
                "b: Boolean",
                "c: Map<String,Int>",
                "d: ()->Unit",
                "e: Any",
                "g: Boolean",
                "h: Int",
                "i: Boolean",
                "j: Int",
                "k: Int",
            )
    }

    @Test
    fun `what does not read is reported with the declaration it is in, at its line`() {
        // expect
        assertThat(FAILURES.keys.map(::failure)).containsExactlyElementsOf(FAILURES.values)
    }

    private fun file(source: String): SourceFile {
        val lexed = KotlinLexer(source.trimIndent()).lex()
        return KotlinParser(lexed.tokens, lexed.docs).file(Path.of("Test.kt"))
    }

    /** Returns the line and message of the failure to read [source], or `no failure`. */
    private fun failure(source: String): String =
        try {
            file(source)
            "no failure"
        } catch (e: SourceSyntaxException) {
            "${e.line} ${e.message}"
        }

    private fun show(argument: Argument): String =
        (argument.name?.let { "$it=" } ?: "") + (if (argument.spread) "*" else "") + show(argument.value)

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
            @file:JvmName("Things")
            @file:Suppress("unused")

            package a.b

            import a.b.C
            import a.b.D as E
            import a.b.*

            typealias Names<T> = List<T>
            typealias Name = String

            const val TOP = 1 + 2
            val <T> List<T>.total: Int get() = 0
            val String?.size2: Int
                get() = 1
            var counter: Int = 0
                private set
            val lazyValue by lazy { 1 }
            val a = 1; val b = 2

            fun <T> Map<String, T>.size3(): Int = size
            fun String?.orEmpty2(): String {
                return this ?: ""
            }
            fun Array<out String>.x() = 1
            fun ((Int) -> Unit).twice() = Unit
            fun ((Int) -> Unit)?.maybe() = Unit
            data class Later
            (
                val a: String,
            )
            fun interface Callback {
                fun call()
            }
            internal @Suppress("x") class Mixed
            @Generic<Int> @Empty() object Holder
            val last"""

        val GENERICS =
            """
            typealias Names<T> = List<T>
            private typealias Code = String

            class Plain

            class Three<
                in A : Comparable<A>,
                @Ann(1) @Other out B,
                C,
            >(val a: A) {
                typealias Left = Int
                private typealias Right<X> = Map<X, Int>

                inner class In<D> where D : Any

                companion object {
                    typealias Tag = String
                }
            }

            interface Source<out T : Any>

            class Soft<out>
            """

        val HEADER =
            """
            /** A box. */
            @[Value Entity(aggregateRoot = true)]
            public data class Box<T : Comparable<T>> @Inject constructor(
                @param:Length(maxLength = 3) val code: String = "x",
                vararg val items: Int,
                private var fn: (Int, name: String) -> Unit,
                val maybe: ((Int) -> String)?,
                val star: List<*>,
                val variance: Map<in String, out Number>,
                val receiver: suspend String.(Int) -> Unit,
                val nested: Outer.Inner<Int>.Leaf?,
                @Suppress("x") open val annotated: @Ann Int?,
                plain: Int,
                val paren: (Int),
                val outs: Box<out>,
                val trailing: Map<String, Int,>,
                val scoped: context(Logger) () -> Unit,
                val context: context,
                val nullableReceiver: Int?.(String) -> Unit,
                val definite: T & Any,
                val later: List<String>
                    ?,
                @Length
                (maxLength = 3) val split: String,
            ) : Base<T>(1), @Ann Iface by delegate, Other by Factory()
                where T : Any, T : Comparable<T> {
            }
            """

        val UNDOCUMENTED =
            """
            data class Plain(
                /** The code. */
                val code: String,
            ) {
                /** A helper. */
                fun helper() = 1

                /** A nested class. */
                class Nested
            }
            """

        val BODY =
            """
            class Body {
                init {
                    println()
                }

                constructor(a: Int) : this(a, 1) {
                }

                constructor(b: String) : super()
                constructor()

                companion object {
                    const val MAX = 10
                }

                object Named

                val wire: String
                    get() = "w"
                val other get() {
                    return 1
                }

                var x = 1
                    set(value) = println(value)
                var y = 2
                    set(value) {
                        field = value
                    }
                val z: Int; get() = 3
                val typed get(): Int = 4
                val backed: List<Int>
                    field = mutableListOf()

                context(log: Logger)
                fun logged() = 1

                override fun toString(): String = "box"

                fun <R> map(f: (Int) -> R): R where R : Any = TODO()

                abstract fun open()

                fun <T : (Int) -> Unit> g() = 1

                private inner class In

                enum class E {
                    @Ann A,
                    B(1) {
                        override fun x() = 1
                    },
                    C;

                    fun f() = 1
                }

                enum class Empty {
                }

                enum class Members { ; val v = 1 }
            }
            """

        val ARGUMENTS =
            $$"""
            @A(
                1, -2, +3, 0x1F, 0b11, 0xFFFFFFFF, 1_000L, 1.5, 2e3, 3f, 'c', "s", "t${X}u", "$Y", "${a, b}", "${}",
                2147483648, -2147483648, 1u, 2uL, 0xFFu, 1e400,
                "${<}", true, false, null, X.Y, C::class, [1, "a"], arrayOf("b"), arrayOf(1, ), (1 + 2) * 3 / 4 % 5 - 6,
                call(), 99999999999999999999, 1e, X.y::z, (), (1, 2), -, 1 +, [1 2], [=], *arrayOf("c"), X.(1), named = "n", =
            )
            class Args
            """

        val SHOWN_ARGUMENTS =
            listOf(
                "int 1",
                "-(int 2)",
                "+(int 3)",
                "int 31",
                "int 3",
                "long 4294967295",
                "long 1000",
                "double 1.5",
                "double 2000.0",
                "float 3.0",
                "Character c",
                "String s",
                "template String t, name X, String u",
                "template name Y",
                "template other a,b",
                "template other ",
                "long 2147483648",
                "-(long 2147483648)",
                "other 1u",
                "other 2uL",
                "other 0xFFu",
                "double Infinity",
                "template other <",
                "Boolean true",
                "Boolean false",
                "null null",
                "name X.Y",
                "class C",
                "array int 1, String a",
                "array String b",
                "array int 1",
                "(((((int 1 + int 2) * int 3) / int 4) % int 5) - int 6)",
                "other call()",
                "other 99999999999999999999",
                "other 1e",
                "other X.y::z",
                "other ()",
                "other (1,2)",
                "other -",
                "other 1+",
                "other [1 2]",
                "other [=]",
                "*array String c",
                "other X.(1)",
                "named=String n",
                "other =",
            )

        val STATEMENTS =
            """
            val a = 1 +
                2
            val b = listOf(1)
                .map { it }
            val c = x
                ?: y
            val d = if (z) 1
                else 2
            val e = (1
                + 2)
            val f = x as? List<Int>
            val g = y is Map<*, *>
            val h = emptyMap<String, Int>()
            val i = name()
            val j = -
                1
            val k = a < b
            val l = 1
            const val m: String = "m";
            val n = object : Comparator<Int> {
                override fun compare(a: Int, b: Int) = 0
            }
            val o =
                3
            val p = "a" +
                "b"
            val s = if (z)
                1
            else
                2
            val t = when (y)
            {
                else -> 0
            }
            val u = 1 in
                list
            val v = a <
                b
            val w = if (z) 1 else
                2
            val x = !
                flag
            val y = object : Marker<Int>
            {
            }
            val z = 1
            val q = foo<A, B>
            val r = a<b>"""

        val SHOWN_STATEMENTS =
            listOf(
                "a (int 1 + int 2)",
                "b other listOf(1).map{it}",
                "c other x?:y",
                "d other if(z)1 else 2",
                "e (int 1 + int 2)",
                "f other x as?List<Int>",
                "g other y is Map<*,*>",
                "h other emptyMap<String,Int>()",
                "i other name()",
                "j other -1",
                "k other a<b",
                "l int 1",
                "m String m",
                "n other object:Comparator<Int>{override fun compare(a:Int,b:Int)=0}",
                "o int 3",
                "p (String a + String b)",
                "s other if(z)1 else 2",
                "t other when(y){else->0}",
                "u other 1 in list",
                "v other a<b",
                "w other if(z)1 else 2",
                "x other !flag",
                "y other object:Marker<Int>{}",
                "z int 1",
                "q other foo<A,B>",
                "r other a<b>",
            )

        val DEFAULTS =
            """
            class Defaults(
                val a: Int = f(1, 2),
                val b: Boolean = 1 < 2,
                val c: Map<String, Int> = emptyMap<String, Int>(),
                val d: () -> Unit = { },
                val e: Any = x as List<Int>,
                val g: Boolean = y is Map<*, *>,
                val h: Int = a.b<c>.d,
                val i: Boolean = a < b && c > d,
                val j: Int = a < 1,
                val k: Int = a<b
            )
            """

        const val LATER_CONSTRUCTORS =
            """
            data class Modifier
            internal constructor(val a: Int) : S()

            class Annotated

            @Inject
            @Named("x") private constructor(val b: Int) : S()

            class Bare
            constructor(val c: Int) : S()

            class Split constructor
            (val d: Int)

            class Without
            @Deprecated("x") private val next = 1

            class Next
            @Deprecated("x")
            internal class Outer(val e: Int) {
                class Nested {}
                private constructor
                (a: Int, b: Int) : this(a)
            }
            """

        const val DELEGATES =
            """
            class Call : MutableMap<String, Int> by HashMap<String, Int>(), S
            class Grouped(i: I?) : I by (i ?: other) { val v = 1 }
            class Member : I by h.value!!, S { val v = 1 }
            class NextLine(i: I) : I
                by
                i
                , S
            { val v = 1 }
            class Chain : I by h
                .get<String>(1)
            val after = 1
            class Operators : I by a as I ?:
                b[0] or c { val v = 1 }
            class Bound<T> : I by x
                where T : Any
            class Anonymous : I by object : Base(1), I by x { val w = 1 }, S { val v = 1 }
            class Bare : I by object { val w = 1 }
            { val v = 1 }
            class Branches : I by if (a) b else (c) { val v = 1 }
            class Blocks : I by if (a) { b }
                else
                { c } { val v = 1 }
            class Cases : I by when (a) { else -> b } { val v = 1 }
            class Subjectless : I by when { else -> b } { val v = 1 }
            class Guarded : I by try { a } catch (e: E) { b } finally { } { val v = 1 }
            class Last : I by x; val end = 1
            """

        const val HEADERS =
            """
            val <T> T.a: Int where T : Any get() = 1
            val <T>
                T.b: T?
                where T : Any, T : I
                get() = null
            val @receiver:A(1) String.c: Int get() = 1
            val ((Int) -> Unit).d: Int get() = 1
            val (String)?.e: Int get() = 1
            val String
                .
                f: Int get() = 1
            val
                g = 1
            fun <T>
                f(a: T) {}
            fun <T> @receiver:A T?
                .f
                () {}
            fun @[A B(1)] List<Int> ? .f() {}
            class
                Generic
                <T>(val x: T)
            object
                Single
            class Holder {
                companion object
                private val x = 1
            }
            typealias
                Alias
                <T>
                = List<T>
            val end = 1
            """

        const val INITIALIZERS =
            """
            val a =
                @A
                1
            val b = @A(1) @[B C]
                listOf(1)
            val c = 1 +
                @A
                2
            val d = object :
                I {}
            val e = object
                : Base(1), I by x {}
            val f = fun(x: Int):
                Int = x
            val g = fun(x: Int)
                = x
            val h = l@ { return@l this@Outer }
            val i = if (x) 1 else @A
                2
            val j = x!!.`)`.y
            val end = 1
            """

        const val TYPES_OVER_LINES =
            """
            val a:
                Int = 1
            val b: (
                Int,
                x:
                List<
                    Int>
            ) ->
                Unit
            val c
                : kotlin.
                Int
                ?
            val d: Int
                .(Int)
                -> Unit
            val e: Int
                get():
                    Int = 2
            fun f():
                Int = 1
            val f: @A
                String = 3
            val g = x as
                Int
            val h: Outer<Int>
                .Inner

            @A
            class Last
            """

        /** Variances in type arguments and type parameters, verified with kotlinc 2.4.21. Two names are no variance. */
        const val VARIANCES =
            """
            val a: List<out (Int) -> Unit>
            val b: List<out @A String>
            val c: List<out
                String>
            val d: Comparable<
                in
                String>?
            val e: List<out suspend (Int) -> Unit>
            val f: Map<out, in>

            class Bound<out : Any>
            class A<out
                T, in @Tag U, @Tag out V, out>
            """

        const val ANNOTATED_TYPES =
            """
            class Box(
                val a: @A () -> Unit,
                val b: @A (Int, String) -> Unit,
                val c: @A(1) () -> Unit,
                val d: @A ((Int) -> Unit)?,
                val e: @A (() -> Unit),
                val f: @A(1) Int,
                val g: @A (1) Int,
                val h: suspend @A (Int)
                    -> Unit,
                val i: List<@A () -> Unit>,
                val j: @[A B(1)] () -> Unit,
                val k: @A({ x -> x }) Int,
                val l: @A @B(1) (Int).() -> Unit,
                val m: @A ((Int) -> Unit).() -> Unit,
            )
            """

        /** Sources that cannot be read, each with the line and message of the failure. */
        val FAILURES =
            linkedMapOf(
                "class" to "1 a name expected, but the file ends",
                "class 1" to "1 a name expected, but found '1'",
                "val x = 1\n}" to "2 a declaration expected, but found '}'",
                "@ValueObject\n" to "1 a declaration expected, but the file ends",
                "foo()" to "1 a declaration expected, but found 'foo'",
                "val x = 1\n\u001A" to "2 a declaration expected, but found U+001A",
                "class A(val a Int)" to "1 A: ':' expected, but found 'Int'",
                "class A(val a: Int]" to "1 A: ')' expected, but found ']'",
                "class A {\n    fun f() { ( ] }\n}" to "2 A: ')' expected, but found ']'",
                "class A {\n    fun f() {\n        (" to "3 A: ')' expected, but the file ends",
                "class A { init x }" to "1 A: '{' expected, but found 'x'",
                "class A { constructor x }" to "1 A: '(' expected, but found 'x'",
                "class A { constructor() : this }" to "1 A: '(' expected, but found '}'",
                "constructor(val a: Int)" to "1 a declaration expected, but found 'constructor'",
                "class A\ninterface B\nval x = 1; private constructor()" to
                    "3 a declaration expected, but found 'constructor'",
                "class A<T" to "1 A: '>' expected, but the file ends",
                "fun <T" to "1 '>' expected, but the file ends",
                "class A<@X" to "1 A: a type parameter expected, but the file ends",
                "class A<1>" to "1 A: a type parameter expected, but found '1'",
                "class A<T U>" to "1 A: '>' expected, but found 'U'",
                "class A<T :>" to "1 A: a type expected, but found '>'",
                "val x: (Int, Int)" to "1 x: '->' expected, but the file ends",
                "import a.b as" to "1 a name after 'as' expected, but the file ends",
                "import a.\nval x" to "1 '*' expected, but found a line break",
                "fun 1()" to "1 a function name expected, but found '1'",
                "fun" to "1 a function name expected, but the file ends",
                "typealias A =" to "1 a type expected, but the file ends",
                "val x\n`by` = 1" to "2 a declaration expected, but found 'by'",
                "@" to "1 a name expected, but the file ends",
                "@X" to "1 a declaration expected, but the file ends",
                "@A(" to "1 ')' expected, but the file ends",
                "@A(x =" to "1 ')' expected, but the file ends",
                "@A(1" to "1 ')' expected, but the file ends",
                "@A(arrayOf(1" to "1 ')' expected, but the file ends",
                "@[A" to "1 ']' expected, but the file ends",
                "data" to "1 a declaration expected, but found 'data'",
                "class A(@X" to "1 A: a parameter expected, but the file ends",
                "class A { class B( }" to "1 B: a parameter expected, but found '}'",
                "val x: Int.?" to "1 x: '(' expected, but found '?'",
                "class A : B by" to "1 A: an expression expected, but the file ends",
                "class A : B by { }" to "1 A: an expression expected, but found '{'",
                "class A where" to "1 A: a type parameter expected, but the file ends",
                "val x: Map<String" to "1 x: '>' expected, but the file ends",
                "val x: (Int" to "1 x: ')' expected, but the file ends",
                "enum class E { @A" to "1 E: '}' expected, but the file ends",
                "enum class E { private val x = 1 }" to "1 E: ',', ';' or '}' expected, but found 'val'",
                "enum class E { A, B\nfun x() = 1 }" to "2 E: ',', ';' or '}' expected, but found 'fun'",
                "enum class E { companion object }" to "1 E: ',', ';' or '}' expected, but found 'object'",
                "class A {" to "1 A: '}' expected, but the file ends",
                "val (a, b) = p" to "1 '->' expected, but found '='",
                "val (a) = p" to "1 a property name expected, but found '='",
                "fun a b()" to "1 '(' expected, but found 'b'",
                "package a." to "1 a declaration expected, but found '.'",
                "context class A" to "1 a declaration expected, but found 'context'",
                "val x: Int." to "1 x: '(' expected, but the file ends",
                "@A(X::" to "1 ')' expected, but the file ends",
            )
    }
}
