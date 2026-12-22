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
import dev.buijs.rialto.export.Dialect
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.readText

/**
 * Tests the annotations against the vocabulary of rialto-spec (`docs/annotations.md`).
 *
 * The names, arguments and places of the annotations must match the specification, and so must the constants of their
 * enumerations. The JVM then has no term that the specification lacks.
 *
 * This test reads [AnnotationSignature.ALL]. [AnnotationSignatureTest] compares that table with the declarations of
 * `rialto-annotations`, so the two tests together cover those declarations too.
 */
class AnnotationVocabularyTest {
    @Test
    fun `every annotation has the name and the arguments of the vocabulary, in order`() {
        // given
        val exported = AnnotationSignature.ALL.mapValues { (_, signature) -> arguments(signature.declaration) }

        // expect
        assertThat(exported).containsExactlyInAnyOrderEntriesOf(vocabulary().mapValues { it.value.arguments })
    }

    @Test
    fun `every annotation goes on the places of the vocabulary`() {
        // given
        val exported =
            AnnotationPlace.entries
                .flatMap { place -> place.annotations.map { it to PLACES.getValue(place) } }
                .groupBy({ it.first }, { it.second })
                .mapValues { (_, places) -> places.filterNotNull().toSet() }

        // expect
        assertThat(exported).containsExactlyInAnyOrderEntriesOf(vocabulary().mapValues { it.value.places })
    }

    @Test
    fun `an enumeration of arguments holds the values of the vocabulary, as constants`() {
        // given
        val exported =
            mapOf(
                "Phase" to Phase.entries.map { it.name },
                "RoleKind" to RoleKind.entries.map { it.name },
            )

        // expect
        assertThat(exported).containsExactlyInAnyOrderEntriesOf(enumerations().mapValues { it.value.map(::constant) })
    }

    @Test
    fun `an argument left out has the value that the docs give no bound or no text`() {
        // given: the compiled declarations, as another compiler reads them
        val defaults =
            AnnotationSignature.ALL.keys
                .flatMap { name ->
                    Class.forName("dev.buijs.rialto.annotations.$name").declaredMethods.toList()
                }.filter { it.defaultValue != null }
                .associate { "${it.declaringClass.simpleName}.${it.name}" to it.defaultValue }

        // expect
        assertThat(defaults).containsExactlyInAnyOrderEntriesOf(DEFAULTS)
    }

    @Test
    fun `no name of the vocabulary is one that Kotlin or Java imports by default`() {
        // given
        val names = vocabulary().keys + enumerations().keys

        // expect
        assertThat(names.filter(::isDefault)).isEmpty()
    }

    /** Returns the annotations of the vocabulary by name. */
    private fun vocabulary(): Map<String, Entry> =
        ANNOTATION
            .findAll(section())
            .associate { row ->
                val (name, arguments, places) = row.destructured
                name to
                    Entry(
                        arguments = NAME.findAll(arguments).map { it.groupValues[1] }.toList(),
                        places.split(", ").toSet(),
                    )
            }

    /** Returns the argument enumerations of the vocabulary, each with its values as the specification writes them. */
    private fun enumerations(): Map<String, List<String>> =
        ENUMERATION
            .findAll(section())
            .associate { row ->
                row.groupValues[1] to
                    NAME.findAll(row.groupValues[2]).map { it.groupValues[1] }.toList()
            }

    /** Returns the section "Vocabulary" of the specification's `docs/annotations.md`. */
    private fun section(): String =
        SPEC
            .readText()
            .replace("\r\n", "\n")
            .substringAfter("\n## Vocabulary\n")
            .substringBefore("\n## ")

    /** Returns the argument names of [declaration], such as `@Length(minLength = …, maxLength = …)`, in order. */
    private fun arguments(declaration: String): List<String> =
        declaration
            .substringAfter('(')
            .removeSuffix(")")
            .split(", ")
            .filter(String::isNotEmpty)
            .map { it.removePrefix("vararg ").removeSuffix(" = …") }

    /**
     * Returns the name of the constant that the JVM uses for a value of the specification.
     *
     * For example `BUSINESS` for `business`, and `MERGE_PATCH` for `merge-patch` or `mergePatch`.
     */
    private fun constant(value: String): String =
        value.replace(Regex("([a-z])([A-Z])"), "$1_$2").replace('-', '_').uppercase()

    /** Checks whether Kotlin or Java imports a class named [name] by default (rule 5 of the vocabulary). */
    private fun isDefault(name: String): Boolean = Dialect.KOTLIN.isDefault(name) || Dialect.JAVA.isDefault(name)

    /** An annotation of the vocabulary, with its [arguments] in order and the [places] where it may be written. */
    private data class Entry(
        val arguments: List<String>,
        val places: Set<String>,
    )

    private companion object {
        /**
         * The path of `docs/annotations.md` in the rialto-spec that the tests read.
         *
         * A published rialto-spec that is older than the vocabulary does not have this file. The test then fails with a
         * message that tells what to use instead.
         */
        val SPEC: Path =
            Path.of(
                requireNotNull(AnnotationVocabularyTest::class.java.getResource("/rialto-spec/docs/annotations.md")) {
                    "The specification has no docs/annotations.md: publish a newer rialto-spec, or test against a " +
                        "checkout with -Prialto.spec=../rialto-spec"
                }.toURI(),
            )

        /** Matches a row of the table of annotations, with its columns name, arguments, places and contract. */
        val ANNOTATION = Regex("""^\| `(\w+)` \| ([^|]*) \| ([^|]*) \| [^|]* \|$""", RegexOption.MULTILINE)

        /** Matches a row of the table of enumerations, with its columns name, values and contract. */
        val ENUMERATION = Regex("""^\| `(\w+)` \| ((?:`[\w-]+`(?:, )?)+) \| [^|]* \|$""", RegexOption.MULTILINE)

        /** The arguments that may be left out, each with the value it then has. */
        val DEFAULTS =
            mapOf<String, Any>(
                "Entity.aggregateRoot" to false,
                "Entity.invariant" to "",
                "Enumeration.extensible" to false,
                "Items.maxItems" to -1,
                "Items.minItems" to -1,
                "Items.uniqueItems" to false,
                "Length.maxLength" to -1,
                "Length.minLength" to -1,
                "Range.exclusiveMaximum" to "",
                "Range.exclusiveMinimum" to "",
                "Range.maximum" to "",
                "Range.minimum" to "",
                "Range.multipleOf" to "",
                "Role.provider" to "",
                "Shape.partial" to false,
                "ValueObject.invariant" to "",
                "ValueObject.wraps" to false,
            )

        /** Matches a name in backticks. */
        val NAME = Regex("""`([\w-]+)`""")

        /**
         * The place in the vocabulary for each [AnnotationPlace] of the export, or null when it takes no annotation.
         */
        val PLACES =
            mapOf(
                AnnotationPlace.CLASS to "type",
                AnnotationPlace.ENUM_CLASS to "type",
                AnnotationPlace.VARIANT to "variant",
                AnnotationPlace.MEMBER to null,
                AnnotationPlace.ENTITY_PROPERTY to "entity property",
                AnnotationPlace.VALUE_PROPERTY to "value property",
                AnnotationPlace.WRAPPED to "wrapper property",
                AnnotationPlace.SHAPE_PROPERTY to "shape property",
                AnnotationPlace.PROJECTION_PROPERTY to "projection property",
                AnnotationPlace.PARAMETER to null,
            )
    }
}
