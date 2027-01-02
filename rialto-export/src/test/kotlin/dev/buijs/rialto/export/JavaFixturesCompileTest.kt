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

import dev.buijs.rialto.annotations.Entity
import dev.buijs.rialto.export.annotations.AnnotationSignature
import dev.buijs.rialto.export.constants.SourceConstants
import dev.buijs.rialto.export.jvmsource.ClassDecl
import dev.buijs.rialto.export.jvmsource.ClassKind
import dev.buijs.rialto.export.jvmsource.Expr
import dev.buijs.rialto.export.jvmsource.JavaLexer
import dev.buijs.rialto.export.jvmsource.JavaParser
import dev.buijs.rialto.export.jvmsource.SourceFile
import dev.buijs.rialto.export.names.SourceClasses
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.StringWriter
import java.lang.classfile.Attributes
import java.lang.classfile.ClassFile
import java.lang.classfile.ClassModel
import java.lang.classfile.FieldModel
import java.lang.reflect.AccessFlag
import java.nio.file.Path
import javax.tools.ToolProvider
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.readText
import kotlin.io.path.relativeTo
import kotlin.io.path.walk

/**
 * Tests the Java parser against `javac`, which compiles the Java fixtures against the annotations.
 *
 * **Parser.** What the export reads from the fixtures must match the class files that `javac` writes. The test compares
 * these parts:
 *
 * - the classes
 * - the components of each record
 * - the constants of each enum
 * - the subtypes of each sealed type
 * - the value of each `static final` field, which is a constant only when `javac` makes it one
 *
 * **Use from Java.** The fixtures also show that the annotations work in Java as docs/annotations.md writes them. They
 * stand on records and their components, with arguments such as `Shipment.class` and `members = {…}`.
 *
 * **Annotations.** The class files of the annotations themselves must be Java 17, with the Kotlin metadata of 2.2.
 */
class JavaFixturesCompileTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `javac compiles every Java fixture, and the parser reads the classes it compiles`() {
        // when
        compile()

        // then
        assertThat(FIXTURES.flatMap(::declared)).containsExactlyInAnyOrderElementsOf(classFiles().map(::binaryName))
    }

    @Test
    fun `the export reads the components, entries, subtypes and constants that javac compiles`() {
        // given
        compile()
        val files = FIXTURES.map(::parse)
        val classes = SourceClasses(files)
        val constants = SourceConstants(files, classes)
        val compiled = classFiles().map { ClassFile.of().parse(it) }

        // when
        val read = compiled.flatMap { read(it, classes, constants) }

        // then
        assertThat(read).containsExactlyElementsOf(compiled.flatMap(::written))
    }

    @Test
    fun `the annotations are class files of Java 17, older than the Java the tools run on`() {
        // when
        val versions =
            (AnnotationSignature.ALL.keys + listOf("Phase", "RoleKind")).associateWith { name ->
                val bytes = classBytes(name)
                ClassFile.of().parse(bytes).majorVersion()
            }

        // then
        assertThat(versions.values.distinct()).containsExactly(ClassFile.JAVA_17_VERSION)
    }

    @Test
    fun `the annotations carry the Kotlin metadata of 2_2, so Kotlin 2_2 and later read them`() {
        // when
        val versions =
            (AnnotationSignature.ALL.keys + listOf("Phase", "RoleKind")).associateWith { name ->
                Class
                    .forName("${ANNOTATIONS.packageName}.$name")
                    .getAnnotation(Metadata::class.java)
                    .metadataVersion
                    .take(2)
            }

        // then
        assertThat(versions.values.distinct()).containsExactly(listOf(2, 2))
    }

    /** Returns the compiled class of the annotation or enum [name]. */
    private fun classBytes(name: String): ByteArray =
        requireNotNull(ANNOTATIONS.getResourceAsStream("$name.class")) { "There is no class '$name'" }
            .use { it.readAllBytes() }

    private fun compile() {
        val compiler = ToolProvider.getSystemJavaCompiler()
        val errors = StringWriter()
        val jar = ANNOTATIONS.protectionDomain.codeSource
        val annotations = Path.of(jar.location.toURI())
        val files = compiler.getStandardFileManager(null, null, null).getJavaFileObjectsFromPaths(FIXTURES)
        val options = listOf("-d", work.toString(), "-classpath", annotations.toString(), "-proc:none", "-nowarn")
        val compiled = compiler.getTask(errors, null, null, options, null, files).call()
        assertThat(compiled).withFailMessage { errors.toString() }.isTrue()
    }

    /** Returns the content of the class file [model], one line per part, in the same form as [read]. */
    private fun written(model: ClassModel): List<String> {
        val name = qualified(model.thisClass().asInternalName())
        val record = model.findAttribute(Attributes.record()).orElse(null)
        // An enum whose entries have bodies is sealed by javac, with those as its subclasses, which have no names.
        val permits =
            model
                .findAttribute(Attributes.permittedSubclasses())
                .map { it.permittedSubclasses().map { c -> c.asInternalName() } }
                ?.orElse(emptyList())
                ?.filterNot(ANONYMOUS::containsMatchIn)
                ?: emptyList()

        val entries = model.fields().filter { it.flags().has(AccessFlag.ENUM) }.map { it.fieldName().stringValue() }
        return listOfNotNull(
            record?.let { "$name record ${it.components().map { c -> c.name().stringValue() }}" },
            entries.takeIf { it.isNotEmpty() }?.let { "$name enum $it" },
            permits.takeIf { it.isNotEmpty() }?.let { "$name permits ${it.map(::qualified).sorted()}" },
        ) + fields(model).map { "$name.${it.fieldName().stringValue()} ${shown(constant(it))}" }
    }

    /** Returns what the export reads of the class of [model], in the same form as [written]. */
    private fun read(
        model: ClassModel,
        classes: SourceClasses,
        constants: SourceConstants,
    ): List<String> {
        val name = qualified(model.thisClass().asInternalName())
        val located = requireNotNull(classes.qualified(name)) { "The sources have no class '$name'" }
        val declaration = located.declaration
        val subtypes =
            classes.all
                .filter { located in classes.supertypes(it) }
                .map { it.qualified }
                .sorted()
        return listOfNotNull(
            declaration.constructor?.takeIf { declaration.kind == ClassKind.RECORD }?.let {
                "$name record ${it.map { p -> p.name }}"
            },
            declaration.entries.takeIf { it.isNotEmpty() }?.let { "$name enum $it" },
            subtypes.takeIf { "sealed" in declaration.modifiers }?.let { "$name permits $it" },
        ) +
            fields(model).map {
                val field = it.fieldName().stringValue()
                "$name.$field ${shown(constants.value(Expr.Name(listOf(field), field), located.inside).value)}"
            }
    }

    /** Returns the `static final` fields of [model], except enum entries and the synthetic fields javac adds. */
    private fun fields(model: ClassModel): List<FieldModel> =
        model.fields().filter { field ->
            val flags = field.flags()
            val written = !flags.has(AccessFlag.ENUM) && !flags.has(AccessFlag.SYNTHETIC)
            val constant = flags.has(AccessFlag.STATIC) && flags.has(AccessFlag.FINAL)
            written && constant
        }

    /**
     * Returns the constant value that `javac` gives [field], or null when it has none.
     *
     * The class file holds a `byte`, `short`, `char` or `boolean` as an `int`. This function converts it back to the
     * type of the field.
     */
    private fun constant(field: FieldModel): Any? {
        val value: Any? =
            field
                .findAttribute(Attributes.constantValue())
                .orElse(null)
                ?.constant()
                ?.constantValue()
        @Suppress("KotlinConstantConditions")
        return when (field.fieldType().stringValue()) {
            "B" -> (value as Int?)?.toByte()
            "S" -> (value as Int?)?.toShort()
            "C" -> (value as Int?)?.let(::Char)
            "Z" -> (value as Int?)?.let { it != 0 }
            else -> value
        }
    }

    /**
     * Returns [value] with its type, such as `Int 1`, or `none` when it is null.
     *
     * This makes the type and the value comparable in one line.
     */
    private fun shown(value: Any?): String = value?.let { "${it::class.simpleName} $it" } ?: "none"

    private fun parse(file: Path): SourceFile {
        val lexed = JavaLexer(file.readText()).lex()
        return JavaParser(lexed.tokens, lexed.docs).file(file)
    }

    /** Returns the binary names of the classes the parser reads in [file], as `javac` names their class files. */
    private fun declared(file: Path): List<String> {
        val source = parse(file)
        val prefix = source.packageName.replace('.', '/') + "/"
        return source.classes.flatMap { binaryNames(prefix, it) }
    }

    private fun binaryNames(
        outer: String,
        declaration: ClassDecl,
    ): List<String> {
        val name = outer + declaration.name
        return listOf(name) + declaration.classes.flatMap { binaryNames("$name$", it) }
    }

    /** Returns the class files `javac` wrote, sorted, except those of anonymous classes, which no declaration names. */
    private fun classFiles(): List<Path> =
        work
            .walk()
            .filter { it.extension == "class" }
            .filterNot { ANONYMOUS.containsMatchIn(binaryName(it)) }
            .sortedBy { binaryName(it) }
            .toList()

    private fun binaryName(classFile: Path): String =
        classFile.relativeTo(work).invariantSeparatorsPathString.removeSuffix(".class")

    /** Returns the qualified name for the internal name [internal], such as `q.Outer.Inner` for `q/Outer$Inner`. */
    private fun qualified(internal: String): String = internal.replace('/', '.').replace('$', '.')

    private companion object {
        val FIXTURES =
            listOf("constants-java", "domain-java", "property-rules-java", "syntax-java").flatMap { name ->
                val directory = resourcePath("/export/$name")
                directory
                    .walk()
                    .filter { it.extension == "java" }
                    .sorted()
                    .toList()
            }

        /** A class of the annotations, used to find them on the classpath of the tests. */
        val ANNOTATIONS = Entity::class.java

        /** Matches the name of an anonymous class, which has a number after a `$`. */
        val ANONYMOUS = Regex("\\$\\d")
    }
}
