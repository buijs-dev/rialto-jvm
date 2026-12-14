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

import dev.buijs.rialto.annotations.Phase
import dev.buijs.rialto.annotations.RoleKind
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.readText

/**
 * Tests the annotations against the vocabulary of rialto-spec (`docs/annotations.md`).
 *
 * Their names, arguments, places and the constants of their enumerations must match the specification, so the JVM
 * names no term the specification does not. The test reads [Signature.ALL]; [SignatureTest] holds that table against
 * the declarations of `rialto-annotations`, so together they cover those declarations too.
 */
class AnnotationVocabularyTest {
    @Test
    fun `every annotation has the name and the arguments of the vocabulary, in order`() {
        // given
        val exported = Signature.ALL.mapValues { (_, signature) -> arguments(signature.declaration) }

        // expect
        assertThat(exported).containsExactlyInAnyOrderEntriesOf(vocabulary().mapValues { it.value.arguments })
    }

    @Test
    fun `every annotation goes on the places of the vocabulary`() {
        // given
        val exported =
            Place.entries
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
     * Returns a value of the specification as the JVM writes it as a constant.
     *
     * For example `BUSINESS` for `business`, and `MERGE_PATCH` for `merge-patch` or `mergePatch`.
     */
    private fun constant(value: String): String =
        value.replace(Regex("([a-z])([A-Z])"), "$1_$2").replace('-', '_').uppercase()

    /** Checks whether Kotlin or Java imports a class named [name] by default (rule 5 of the vocabulary). */
    private fun isDefault(name: String): Boolean = Dialect.KOTLIN.isDefault(name) || Dialect.JAVA.isDefault(name)

    /** An annotation of the vocabulary: its [arguments] in order, and the [places] it goes on. */
    private data class Entry(
        val arguments: List<String>,
        val places: Set<String>,
    )

    private companion object {
        /**
         * The path of `docs/annotations.md` in the rialto-spec the tests read.
         *
         * A published rialto-spec older than the vocabulary lacks the file; the test then fails with a message on
         * what to use instead, not with a null.
         */
        val SPEC: Path =
            Path.of(
                requireNotNull(AnnotationVocabularyTest::class.java.getResource("/rialto-spec/docs/annotations.md")) {
                    "The specification has no docs/annotations.md: publish a newer rialto-spec, or test against a " +
                        "checkout with -Prialto.spec=../rialto-spec"
                }.toURI(),
            )

        /** Matches a row of the table of annotations: `| `Name` | arguments | places | contract |`. */
        val ANNOTATION = Regex("""^\| `(\w+)` \| ([^|]*) \| ([^|]*) \| [^|]* \|$""", RegexOption.MULTILINE)

        /** Matches a row of the table of enumerations: `| `Name` | values | contract |`. */
        val ENUMERATION = Regex("""^\| `(\w+)` \| ((?:`[\w-]+`(?:, )?)+) \| [^|]* \|$""", RegexOption.MULTILINE)

        /** Matches a name in backticks. */
        val NAME = Regex("""`([\w-]+)`""")

        /** The vocabulary's place for each [Place] of the export; null for a place that takes no annotation. */
        val PLACES =
            mapOf(
                Place.CLASS to "type",
                Place.ENUM_CLASS to "type",
                Place.VARIANT to "variant",
                Place.MEMBER to null,
                Place.ENTITY_PROPERTY to "entity property",
                Place.VALUE_PROPERTY to "value property",
                Place.WRAPPED to "wrapper property",
                Place.SHAPE_PROPERTY to "shape property",
                Place.PROJECTION_PROPERTY to "projection property",
                Place.PARAMETER to null,
            )
    }
}
