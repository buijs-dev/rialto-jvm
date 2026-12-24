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

import dev.buijs.rialto.annotations.Entity
import dev.buijs.rialto.core.diagnostics.api.Outcome
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.export.ExportTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.io.StringWriter
import java.nio.file.Path
import javax.tools.ToolProvider
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText

/**
 * Tests that a constant in an annotation argument is found where the compiler of its language finds it.
 *
 * The rules are in docs/annotations.md. The Kotlin cases were compiled once with kotlinc 2.4.
 *
 * This test compiles the Java cases with javac. The expected outcome includes the verdict of javac, so javac and the
 * export have to agree.
 */
class ConstantScopeTest : ExportTestBase() {
    @Test
    fun `Kotlin finds a constant where kotlinc finds it, and reports it where kotlinc does`() {
        // expect
        assertThat(KOTLIN.map { "${it.name} ${outcome(it.files)}" })
            .containsExactlyElementsOf(KOTLIN.map { "${it.name} ${it.expected}" })
    }

    @Test
    fun `Java finds a constant where javac finds it, and reports it where javac does`() {
        // expect
        assertThat(JAVA.map { "${it.name} ${javac(it.files)} ${outcome(it.files)}" })
            .containsExactlyElementsOf(JAVA.map { "${it.name} ${it.expected}" })
    }

    @Test
    fun `Java and Kotlin find each other's constants, and a constant is computed where it is declared`() {
        // expect
        assertThat(MIXED.map { "${it.name} ${outcome(it.files)}" })
            .containsExactlyElementsOf(MIXED.map { "${it.name} ${it.expected}" })
    }

    /**
     * Returns what the export reads from `A`, which is its invariant or else the maximum length of `x`.
     *
     * When the export fails, the result holds the messages of its findings, joined by ` | `.
     */
    private fun outcome(files: Map<String, String>): String =
        when (val outcome = buildFiles(files)) {
            is Outcome.Ok -> {
                val type = outcome.value.types.getValue("A") as TypeDecl.Value
                (type.invariant ?: type.properties.getValue("x").maxLength).toString()
            }
            is Outcome.Nok -> {
                outcome.diagnostics.joinToString(" | ") { it.message }
            }
        }

    /** Returns `compiles` or `does not compile`, as javac compiles [files] against the annotations. */
    private fun javac(files: Map<String, String>): String {
        val directory = createTempDirectory(work, "javac")
        val paths =
            files.map { (name, text) ->
                directory.resolve(name).also { it.parent.createDirectories() }.apply { writeText(text) }
            }

        val compiler = ToolProvider.getSystemJavaCompiler()
        val annotations =
            Path.of(
                Entity::class.java.protectionDomain.codeSource.location
                    .toURI(),
            )
        val sources = compiler.getStandardFileManager(null, null, null).getJavaFileObjectsFromPaths(paths)
        val options = listOf("-d", directory.resolve("out").toString(), "-classpath", annotations.toString())
        val compiled = compiler.getTask(StringWriter(), null, null, options, null, sources).call()
        return if (compiled) "compiles" else "does not compile"
    }

    /** A named case, with its source files by path and what the test expects of them. */
    private class Case(
        val name: String,
        val expected: String,
        val files: Map<String, String>,
    )

    private companion object {
        const val KT = "import dev.buijs.rialto.annotations.Length\nimport dev.buijs.rialto.annotations.ValueObject\n"
        const val JV = "import dev.buijs.rialto.annotations.Length;\nimport dev.buijs.rialto.annotations.ValueObject;\n"
        const val A = "@ValueObject\ndata class A(@Length(maxLength = MAX) val x: String)"
        const val JA = "@ValueObject\npublic record A(@Length(maxLength = MAX) String x) {}"
        const val MISSING = "A.x: @Length(maxLength = MAX): MAX is not in scope, though the sources declare"

        /** The Kotlin cases, each expecting what kotlinc does with it. */
        val KOTLIN =
            listOf(
                Case(
                    name = "k01: an object of the package needs its name",
                    expected = "$MISSING p.Limits.MAX",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\n$A",
                            "p/Limits.kt" to "package p\nobject Limits { const val MAX = 1 }",
                        ),
                ),
                Case(
                    name = "k02: a top-level constant of the package",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\n$A",
                            "p/Limits.kt" to "package p\nconst val MAX = 1",
                        ),
                ),
                Case(
                    name = "k03: a top-level constant of another package needs an import",
                    expected = "$MISSING q.MAX",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\n$A",
                            "q/Limits.kt" to "package q\nconst val MAX = 1",
                        ),
                ),
                Case(
                    name = "k04: a package imported with *",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\nimport q.*\n$A",
                            "q/Limits.kt" to "package q\nconst val MAX = 1",
                        ),
                ),
                Case(
                    name = "k05: a constant of an object imported by its name",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\nimport q.Limits.MAX\n$A",
                            "q/Limits.kt" to "package q\nobject Limits { const val MAX = 1 }",
                        ),
                ),
                Case(
                    name = "k06: an object imported with * brings nothing",
                    expected = "$MISSING q.Limits.MAX",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\nimport q.Limits.*\n$A",
                            "q/Limits.kt" to "package q\nobject Limits { const val MAX = 1 }",
                        ),
                ),
                Case(
                    name = "k07: a parameter sees the companion of its class",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\n$A {\n    companion object { const val MAX = 1 }\n}",
                        ),
                ),
                Case(
                    name = "k08: the class does not see its own companion",
                    expected =
                        "A: @ValueObject(invariant = RULE): RULE is not in scope, though the sources " +
                            "declare p.A.RULE",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\n@ValueObject(invariant = RULE)\n" +
                                "data class A(val x: String) {\n    companion object { const val RULE = \"r\" }\n}",
                        ),
                ),
                Case(
                    name = "k09: the companion of an enclosing class",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\nclass Outer {\n    companion object { const val MAX = 1 }\n$A\n}",
                        ),
                ),
                Case(
                    name = "k10: an enclosing object",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\nobject Limits {\n    const val MAX = 1\n$A\n}",
                        ),
                ),
                Case(
                    name = "k11: an import with an alias",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\nimport q.Limits.MAX as LIMIT\n" +
                                "@ValueObject\ndata class A(@Length(maxLength = LIMIT) val x: String)",
                            "q/Limits.kt" to "package q\nobject Limits { const val MAX = 1 }",
                        ),
                ),
                Case(
                    name = "k12: the package goes before an import with *",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\nimport q.*\n$A",
                            "p/Limits.kt" to "package p\nconst val MAX = 1",
                            "q/Limits.kt" to "package q\nconst val MAX = 2",
                        ),
                ),
                Case(
                    name = "k13: an import by name goes before the package",
                    expected = "2",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\nimport q.MAX\n$A",
                            "p/Limits.kt" to "package p\nconst val MAX = 1",
                            "q/Limits.kt" to "package q\nconst val MAX = 2",
                        ),
                ),
                Case(
                    name = "k14: two imports with * of one name are ambiguous",
                    expected = "A.x: @Length(maxLength = MAX): MAX is ambiguous: q.MAX and r.MAX",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\nimport q.*\nimport r.*\n$A",
                            "q/Limits.kt" to "package q\nconst val MAX = 2",
                            "r/Limits.kt" to "package r\nconst val MAX = 3",
                        ),
                ),
                Case(
                    name = "k15: a qualified name needs its class in scope",
                    expected =
                        "A.x: @Length(maxLength = Limits.MAX): Limits.MAX is not in scope, though the sources " +
                            "declare " +
                            "q.Limits.MAX",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\n@ValueObject\ndata class A(@Length(maxLength = Limits.MAX) val x: String)",
                            "q/Limits.kt" to "package q\nobject Limits { const val MAX = 1 }",
                        ),
                ),
                Case(
                    name = "k16: the companion of an interface is not inherited",
                    expected = "$MISSING p.Limits.MAX",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\ninterface Limits {\n    companion object { const val MAX = 1 }\n}\n$A : Limits",
                        ),
                ),
                Case(
                    name = "k17: an object that encloses an enclosing object",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\nobject Limits {\n    const val MAX = 1\n    object Inner {\n$A\n    }\n}",
                        ),
                ),
                Case(
                    name = "k18: the companion of a superclass",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\nopen class Base {\n    companion object { const val MAX = 1 }\n}\n$A : Base()",
                        ),
                ),
                Case(
                    name = "k19: the companion goes before the package",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\n$A {\n    companion object { const val MAX = 1 }\n}",
                            "p/Limits.kt" to "package p\nconst val MAX = 2",
                        ),
                ),
                Case(
                    name = "k20: a static field of Java imported by its name",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\nimport q.JLimits.MAX\n$A",
                            "q/JLimits.java" to "package q;\npublic class JLimits { public static final int MAX = 1; }",
                        ),
                ),
                Case(
                    name = "k21: the class sees an enclosing object",
                    expected = "r",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\nobject Limits {\n    const val RULE = \"r\"\n" +
                                "@ValueObject(invariant = RULE)\ndata class A(val x: String)\n}",
                        ),
                ),
                Case(
                    name = "k22: a companion is not imported by the name of its class",
                    expected = "$MISSING q.B.MAX",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\nimport q.B.MAX\n$A",
                            "q/B.kt" to "package q\nclass B {\n    companion object { const val MAX = 1 }\n}",
                        ),
                ),
                Case(
                    name = "k23: the companion of a superclass further up",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\nopen class Base {\n    companion object { const val MAX = 1 }\n}\n" +
                                "open class Middle : Base()\n$A : Middle()",
                        ),
                ),
                Case(
                    name = "k24: a Java class imported with *",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\nimport q.JLimits.*\n$A",
                            "q/JLimits.java" to "package q;\npublic class JLimits { public static final int MAX = 1; }",
                        ),
                ),
                Case(
                    name = "k25: the own companion goes before that of a superclass",
                    expected = "2",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\nopen class Base {\n    companion object { const val MAX = 1 }\n}\n" +
                                "$A : Base() {\n    companion object { const val MAX = 2 }\n}",
                        ),
                ),
                Case(
                    name = "k26: a static field of a Java superclass",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\nimport q.JBase\n$A : JBase()",
                            "q/JBase.java" to "package q;\npublic class JBase { public static final int MAX = 1; }",
                        ),
                ),
                Case(
                    name = "k27: a qualified name does not find the companion of a superclass",
                    expected = "A.x: @Length(maxLength = Sub.MAX) is not a literal or a constant of the sources",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\nopen class Base {\n    companion object { const val MAX = 1 }\n}\n" +
                                "class Sub : Base()\n@ValueObject\ndata class A(@Length(maxLength = Sub.MAX) val x: String)",
                        ),
                ),
                Case(
                    name = "k28: a parameter sees a class nested in its own",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\n@ValueObject\ndata class A(@Length(maxLength = Inner.MAX) val x: " +
                                "String) {\n" +
                                "    object Inner { const val MAX = 1 }\n}",
                        ),
                ),
                Case(
                    name = "k29: the package without a name is not in scope of another",
                    expected = "$MISSING MAX",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\n$A",
                            "Root.kt" to "const val MAX = 1",
                        ),
                ),
                Case(
                    name = "k30: a field of a Java interface is not inherited",
                    expected = "$MISSING q.JFace.MAX",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\nimport q.JFace\n$A : JFace",
                            "q/JFace.java" to "package q;\npublic interface JFace { int MAX = 1; }",
                        ),
                ),
                Case(
                    name = "k31: the class does not see a class nested in it",
                    expected =
                        "A: @ValueObject(invariant = Inner.RULE): Inner.RULE is not in scope, though the sources " +
                            "declare " +
                            "p.A.Inner.RULE",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\n@ValueObject(invariant = Inner.RULE)\ndata class A(val x: String) " +
                                "{\n" +
                                "    object Inner { const val RULE = \"r\" }\n}",
                        ),
                ),
                Case(
                    name = "k33: a class of a package imported with *",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\nimport q.*\n@ValueObject\ndata class A(@Length(maxLength = Limits.MAX) val x: String)",
                            "q/Limits.kt" to "package q\nobject Limits { const val MAX = 1 }",
                        ),
                ),
                Case(
                    name = "k32: a class nested in a superclass",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\nopen class Base {\n    object Inner { const val MAX = 1 }\n}\n" +
                                "@ValueObject\ndata class A(@Length(maxLength = Inner.MAX) val x: String) : Base()",
                        ),
                ),
                Case(
                    name = "k34: a private constant of another file of the package is passed over",
                    expected = "2",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\nimport q.*\n$A",
                            "p/Hidden.kt" to "package p\nprivate const val MAX = 1",
                            "q/Q.kt" to "package q\nconst val MAX = 2",
                        ),
                ),
                Case(
                    name = "k35: each file sees its own private constant",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\nprivate const val MAX = 1\n$A",
                            "p/Other.kt" to "package p\nprivate const val MAX = 2",
                        ),
                ),
                Case(
                    name = "k36: a private constant of another file is not in scope",
                    expected = "$MISSING p.MAX",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\n$A",
                            "p/Hidden.kt" to "package p\nprivate const val MAX = 1",
                        ),
                ),
                Case(
                    name = "k37: a private constant that an import with * would bring is passed over",
                    expected = "2",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\nimport q.*\nimport r.*\n$A",
                            "q/Q.kt" to "package q\nprivate const val MAX = 1",
                            "r/R.kt" to "package r\nconst val MAX = 2",
                        ),
                ),
                Case(
                    name = "k38: the class sees a private constant of its companion",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\nconst val MAX = 2\n$A {\n" +
                                "    companion object { private const val MAX = 1 }\n}",
                        ),
                ),
                Case(
                    name = "k39: a private constant in the companion of a superclass is not inherited",
                    expected = "2",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\nconst val MAX = 2\nopen class Base {\n" +
                                "    companion object { private const val MAX = 1 }\n}\n$A : Base()",
                        ),
                ),
                Case(
                    name = "k40: a private companion of a superclass is not inherited",
                    expected = "2",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\nconst val MAX = 2\nopen class Base {\n" +
                                "    private companion object { const val MAX = 1 }\n}\n$A : Base()",
                        ),
                ),
                Case(
                    name = "k41: a class inside its superclass sees what is private there",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\nopen class Base {\n" +
                                "    companion object { private const val MAX = 1 }\n    class Mid {\n" +
                                "        companion object { const val MAX = 2 }\n        $A : Base()\n    }\n" +
                                "}",
                        ),
                ),
                Case(
                    name = "k42: a private object of another file is passed over",
                    expected = "2",
                    files =
                        mapOf(
                            "p/A.kt" to
                                "package p\n$KT\nimport q.*\n@ValueObject\n" +
                                "data class A(@Length(maxLength = Limits.MAX) val x: String)",
                            "p/Hidden.kt" to "package p\nprivate object Limits { const val MAX = 1 }",
                            "q/Q.kt" to "package q\nobject Limits { const val MAX = 2 }",
                        ),
                ),
                Case(
                    name = "k43: a Java field that is not visible is passed over",
                    expected = "3",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\nimport q.Hidden.*\nimport q.Internal.*\nimport r.*\n$A",
                            "q/Hidden.java" to "package q;\npublic class Hidden { private static final int MAX = 1; }",
                            "q/Internal.java" to "package q;\npublic class Internal { static final int MAX = 2; }",
                            "r/R.kt" to "package r\nconst val MAX = 3",
                        ),
                ),
            )

        /** The Java cases, each expecting whether javac compiles it and what the export reads. */
        val JAVA =
            listOf(
                Case(
                    name = "j01: a class of the package needs its name",
                    expected = "does not compile $MISSING p.Limits.MAX",
                    files =
                        mapOf(
                            "p/A.java" to "package p;\n$JV\n$JA",
                            "p/Limits.java" to "package p;\npublic class Limits { public static final int MAX = 2; }",
                        ),
                ),
                Case(
                    name = "j02: a static import by name",
                    expected = "compiles 2",
                    files =
                        mapOf(
                            "p/A.java" to "package p;\n$JV\nimport static q.Limits.MAX;\n$JA",
                            "q/Limits.java" to "package q;\npublic class Limits { public static final int MAX = 2; }",
                        ),
                ),
                Case(
                    name = "j03: a static import with *",
                    expected = "compiles 2",
                    files =
                        mapOf(
                            "p/A.java" to "package p;\n$JV\nimport static q.Limits.*;\n$JA",
                            "q/Limits.java" to "package q;\npublic class Limits { public static final int MAX = 2; }",
                        ),
                ),
                Case(
                    name = "j04: a component sees the fields of its record",
                    expected = "compiles 1",
                    files =
                        mapOf(
                            "p/A.java" to
                                "package p;\n$JV\n@ValueObject\npublic record A(@Length(maxLength = MAX) String x) " +
                                "{\n" +
                                "    static final int MAX = 1;\n}",
                        ),
                ),
                Case(
                    name = "j05: the record does not see its own fields",
                    expected =
                        "does not compile A: @ValueObject(invariant = RULE): RULE is not in scope, though the " +
                            "sources " +
                            "declare p.A.RULE",
                    files =
                        mapOf(
                            "p/A.java" to
                                "package p;\n$JV\n@ValueObject(invariant = RULE)\npublic record A(String x) {\n" +
                                "    static final String RULE = \"r\";\n}",
                        ),
                ),
                Case(
                    name = "j06: a field of an interface it implements",
                    expected = "compiles 1",
                    files =
                        mapOf(
                            "p/A.java" to
                                "package p;\n$JV\n@ValueObject\npublic record A(@Length(maxLength = MAX) String x) implements Limits {}",
                            "p/Limits.java" to "package p;\npublic interface Limits { int MAX = 1; }",
                        ),
                ),
                Case(
                    name = "j07: a field of an enclosing class",
                    expected = "compiles 1",
                    files =
                        mapOf(
                            "p/Outer.java" to
                                "package p;\n$JV\npublic class Outer {\n    static final int MAX = 1;\n$JA\n}",
                        ),
                ),
                Case(
                    name = "j08: a qualified name of a class of the package",
                    expected = "compiles 2",
                    files =
                        mapOf(
                            "p/A.java" to
                                "package p;\n$JV\n@ValueObject\npublic record A(@Length(maxLength = Limits.MAX) String x) {}",
                            "p/Limits.java" to "package p;\npublic class Limits { public static final int MAX = 2; }",
                        ),
                ),
                Case(
                    name = "j09: a qualified name needs its class in scope",
                    expected =
                        "does not compile A.x: @Length(maxLength = Limits.MAX): Limits.MAX is not in scope, though " +
                            "the " +
                            "sources declare q.Limits.MAX",
                    files =
                        mapOf(
                            "p/A.java" to
                                "package p;\n$JV\n@ValueObject\npublic record A(@Length(maxLength = Limits.MAX) String x) {}",
                            "q/Limits.java" to "package q;\npublic class Limits { public static final int MAX = 2; }",
                        ),
                ),
                Case(
                    name = "j10: two static imports with * of one name are ambiguous",
                    expected =
                        "does not compile A.x: @Length(maxLength = MAX): MAX is ambiguous: q.Limits.MAX and r.Limits.MAX",
                    files =
                        mapOf(
                            "p/A.java" to "package p;\n$JV\nimport static q.Limits.*;\nimport static r.Limits.*;\n$JA",
                            "q/Limits.java" to "package q;\npublic class Limits { public static final int MAX = 2; }",
                            "r/Limits.java" to "package r;\npublic class Limits { public static final int MAX = 3; }",
                        ),
                ),
                Case(
                    name = "j11: a static import by name goes before one with *",
                    expected = "compiles 3",
                    files =
                        mapOf(
                            "p/A.java" to
                                "package p;\n$JV\n" +
                                "import static q.Limits.*;\nimport static r.Limits.MAX;\n$JA",
                            "q/Limits.java" to "package q;\npublic class Limits { public static final int MAX = 2; }",
                            "r/Limits.java" to "package r;\npublic class Limits { public static final int MAX = 3; }",
                        ),
                ),
                Case(
                    name = "j12: a field of the record goes before a static import",
                    expected = "compiles 1",
                    files =
                        mapOf(
                            "p/A.java" to
                                "package p;\n$JV\nimport static q.Limits.MAX;\n@ValueObject\n" +
                                "public record A(@Length(maxLength = MAX) String x) {\n    static final int MAX = 1;\n}",
                            "q/Limits.java" to "package q;\npublic class Limits { public static final int MAX = 2; }",
                        ),
                ),
                Case(
                    name = "j13: a field of an interface further up",
                    expected = "compiles 1",
                    files =
                        mapOf(
                            "p/A.java" to
                                "package p;\n$JV\n@ValueObject\npublic record A(@Length(maxLength = MAX) String x) implements Limits {}",
                            "p/Base.java" to "package p;\npublic interface Base { int MAX = 1; }",
                            "p/Limits.java" to "package p;\npublic interface Limits extends Base {}",
                        ),
                ),
                Case(
                    name = "j14: a qualified name finds an inherited field",
                    expected = "compiles 1",
                    files =
                        mapOf(
                            "p/A.java" to
                                "package p;\n$JV\n" +
                                "@ValueObject\npublic record A(@Length(maxLength = Sub.MAX) String x) {}",
                            "p/Limits.java" to "package p;\npublic interface Limits { int MAX = 1; }",
                            "p/Sub.java" to "package p;\npublic record Sub() implements Limits {}",
                        ),
                ),
                Case(
                    name = "j15: the record sees a field of an enclosing class",
                    expected = "compiles r",
                    files =
                        mapOf(
                            "p/Outer.java" to
                                "package p;\n$JV\npublic class Outer {\n    static final String RULE = \"r\";\n" +
                                "@ValueObject(invariant = RULE)\npublic record A(String x) {}\n}",
                        ),
                ),
                Case(
                    name = "j16: a component sees a class nested in its record",
                    expected = "compiles 1",
                    files =
                        mapOf(
                            "p/A.java" to
                                "package p;\n$JV\n@ValueObject\npublic record A(@Length(maxLength = Inner.MAX) " +
                                "String x) {\n" +
                                "    static final class Inner { static final int MAX = 1; }\n}",
                        ),
                ),
                Case(
                    name = "j17: the record does not see a class nested in it",
                    expected =
                        "does not compile A: @ValueObject(invariant = Inner.RULE): Inner.RULE is not in scope, " +
                            "though the " +
                            "sources declare p.A.Inner.RULE",
                    files =
                        mapOf(
                            "p/A.java" to
                                "package p;\n$JV\n@ValueObject(invariant = Inner.RULE)\npublic record A(String x) {\n" +
                                "    static final class Inner { static final String RULE = \"r\"; }\n}",
                        ),
                ),
                Case(
                    name = "j19: a field inherited along two paths is one field",
                    expected = "compiles 1",
                    files =
                        mapOf(
                            "p/A.java" to
                                "package p;\n$JV\n@ValueObject\npublic record A(@Length(maxLength = MAX) String x) implements Left, Right {}",
                            "p/Left.java" to "package p;\npublic interface Left extends Base {}",
                            "p/Right.java" to "package p;\npublic interface Right extends Base {}",
                            "p/Base.java" to "package p;\npublic interface Base { int MAX = 1; }",
                        ),
                ),
                Case(
                    name = "j20: a class inherited along two paths is one class",
                    expected = "compiles 1",
                    files =
                        mapOf(
                            "p/A.java" to
                                "package p;\n$JV\n@ValueObject\npublic record A(@Length(maxLength = Inner.MAX) String x) implements Left, Right {}",
                            "p/Left.java" to "package p;\npublic interface Left extends Base {}",
                            "p/Right.java" to "package p;\npublic interface Right extends Base {}",
                            "p/Base.java" to
                                "package p;\npublic interface Base {\n    final class Inner { public static final int MAX = 1; }\n}",
                        ),
                ),
                Case(
                    name = "j21: a class of a package imported with *",
                    expected = "compiles 2",
                    files =
                        mapOf(
                            "p/A.java" to
                                "package p;\n$JV\nimport q.*;\n@ValueObject\npublic record A(@Length(maxLength = Limits.MAX) String x) {}",
                            "q/Limits.java" to "package q;\npublic class Limits { public static final int MAX = 2; }",
                        ),
                ),
                Case(
                    name = "j22: a class nested in a class imported with *",
                    expected = "compiles 1",
                    files =
                        mapOf(
                            "p/A.java" to
                                "package p;\n$JV\nimport q.Outer.*;\n@ValueObject\npublic record A(@Length(maxLength = Inner.MAX) String x) {}",
                            "q/Outer.java" to
                                "package q;\npublic class Outer {\n    public static class Inner { public static final int MAX = 1; }\n}",
                        ),
                ),
                Case(
                    name = "j23: an import with * that is not static brings no field",
                    expected = "does not compile $MISSING q.Limits.MAX",
                    files =
                        mapOf(
                            "p/A.java" to "package p;\n$JV\nimport q.Limits.*;\n$JA",
                            "q/Limits.java" to "package q;\npublic class Limits { public static final int MAX = 2; }",
                        ),
                ),
                Case(
                    name = "j18: a field an enclosing class inherits",
                    expected = "compiles 1",
                    files =
                        mapOf(
                            "p/Outer.java" to "package p;\n$JV\npublic class Outer extends q.Base {\n$JA\n}",
                            "q/Base.java" to "package q;\npublic class Base { public static final int MAX = 1; }",
                        ),
                ),
                Case(
                    name = "j24: a private field is not inherited, also within one top-level class",
                    expected = "compiles 2",
                    files =
                        mapOf(
                            "p/Outer.java" to
                                "package p;\n$JV\npublic interface Outer {\n    int MAX = 2;\n" +
                                "    class Base { private static final int MAX = 1; }\n" +
                                "    class Sub extends Base {\n        $JA\n    }\n}",
                        ),
                ),
                Case(
                    name = "j25: a private field of a class in the same top-level class is seen by its name",
                    expected = "compiles 1",
                    files =
                        mapOf(
                            "p/Outer.java" to
                                "package p;\n$JV\npublic class Outer {\n" +
                                "    static class Limits { private static final int MAX = 1; }\n" +
                                "    @ValueObject\n" +
                                "    public record A(@Length(maxLength = Limits.MAX) String x) {}\n}",
                        ),
                ),
                Case(
                    name = "j26: static imports with * pass over what they cannot see",
                    expected = "compiles 4",
                    files =
                        mapOf(
                            "p/A.java" to
                                "package p;\n$JV\nimport static q.Hidden.*;\nimport static q.Internal.*;\n" +
                                "import static q.Guarded.*;\nimport static q.Open.*;\n$JA",
                            "q/Hidden.java" to "package q;\npublic class Hidden { private static final int MAX = 1; }",
                            "q/Internal.java" to "package q;\npublic class Internal { static final int MAX = 2; }",
                            "q/Guarded.java" to
                                "package q;\npublic class Guarded { protected static final int MAX = 3; }",
                            "q/Open.java" to "package q;\npublic class Open { public static final int MAX = 4; }",
                        ),
                ),
                Case(
                    name = "j27: a field without visibility is inherited in its own package only",
                    expected = "compiles 2",
                    files =
                        mapOf(
                            "p/Outer.java" to
                                "package p;\n$JV\npublic class Outer {\n    static final int MAX = 2;\n" +
                                "    static class Sub extends q.Base {\n        $JA\n    }\n}",
                            "q/Base.java" to "package q;\npublic class Base { static final int MAX = 1; }",
                        ),
                ),
                Case(
                    name = "j28: a protected field is inherited in every package",
                    expected = "compiles 1",
                    files =
                        mapOf(
                            "p/Outer.java" to
                                "package p;\n$JV\npublic class Outer {\n    static final int MAX = 2;\n" +
                                "    static class Sub extends q.Base {\n        $JA\n    }\n}",
                            "q/Base.java" to "package q;\npublic class Base { protected static final int MAX = 1; }",
                        ),
                ),
            )

        /** Cases of Java with Kotlin, and of constants whose values name other constants. */
        val MIXED =
            listOf(
                Case(
                    name = "m1: Java names a constant of a Kotlin object by its class",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.java" to
                                "package p;\n$JV\n@ValueObject\npublic record A(@Length(maxLength = Limits.MAX) String x) {}",
                            "p/Limits.kt" to "package p\nobject Limits { const val MAX = 1 }",
                        ),
                ),
                Case(
                    name = "m2: Java imports a constant of a companion by the name of its class",
                    expected = "1",
                    files =
                        mapOf(
                            "p/A.java" to "package p;\n$JV\nimport static q.B.MAX;\n$JA",
                            "q/B.kt" to "package q\nclass B {\n    companion object { const val MAX = 1 }\n}",
                        ),
                ),
                Case(
                    name = "m3: Java does not read a top-level constant of Kotlin",
                    expected = "A.x: @Length(maxLength = LimitsKt.MAX) is not a literal or a constant of the sources",
                    files =
                        mapOf(
                            "p/A.java" to
                                "package p;\n$JV\n@ValueObject\npublic record A(@Length(maxLength = LimitsKt.MAX) String x) {}",
                            "p/Limits.kt" to "package p\nconst val MAX = 1",
                        ),
                ),
                Case(
                    name = "m4: a constant names another through the imports of its own file",
                    expected = "50",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\nimport limits.OrderLimits.MAX\n$A",
                            "limits/OrderLimits.kt" to
                                "package limits\nimport base.Units.STEP\nobject OrderLimits { const val MAX = STEP * 10 }",
                            "base/Units.kt" to "package base\nobject Units { const val STEP = 5 }",
                        ),
                ),
                Case(
                    name = "m5: not through those of the file of the argument",
                    expected =
                        "A.x: @Length(maxLength = MAX): STEP is not in scope, though the sources declare " +
                            "base.Units.STEP " +
                            "(in the value of limits.OrderLimits.MAX)",
                    files =
                        mapOf(
                            "p/A.kt" to "package p\n$KT\nimport base.Units.STEP\nimport limits.OrderLimits.MAX\n$A",
                            "limits/OrderLimits.kt" to
                                "package limits\nobject OrderLimits { const val MAX = STEP * 10 }",
                            "base/Units.kt" to "package base\nobject Units { const val STEP = 5 }",
                        ),
                ),
            )
    }
}
