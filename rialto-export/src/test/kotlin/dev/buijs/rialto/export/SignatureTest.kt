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

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText

/** Tests [Signature.ALL] against the declarations of `rialto-annotations`, so that neither drifts from the other. */
class SignatureTest {
    @Test
    fun `the table holds every annotation as rialto-annotations declares it`() {
        // given
        val declared = ANNOTATIONS.listDirectoryEntries("*.kt").flatMap { declarations(it.readText()) }

        // expect
        assertThat(declared).hasSize(Signature.ALL.size)
        assertThat(Signature.ALL.values.map { it.declaration }).containsExactlyInAnyOrderElementsOf(declared)
    }

    /** Returns each `annotation class` in [source] as a hint shows it: `@Length(minLength = …, maxLength = …)`. */
    private fun declarations(source: String): List<String> =
        ANNOTATION
            .findAll(source)
            .map { annotation ->
                val parameters =
                    PARAMETER.findAll(annotation.groupValues[2]).map { parameter ->
                        val (vararg, name, default) = parameter.destructured
                        vararg + name + if (default.isEmpty()) "" else " = …"
                    }

                "@${annotation.groupValues[1]}(${parameters.joinToString(", ")})"
            }.toList()

    private companion object {
        /** The sources of `rialto-annotations`, relative to this module's directory, where Gradle runs its tests. */
        val ANNOTATIONS: Path = Path.of("../rialto-annotations/src/main/kotlin/dev/buijs/rialto/annotations")

        /** Matches `annotation class Name` with its parameters, one per line, when it has them. */
        val ANNOTATION = Regex("""annotation class (\w+)(?:\((.*?)\n\))?""", RegexOption.DOT_MATCHES_ALL)

        /** Matches a parameter of an annotation class: `val name: Type`, optionally `vararg` or with a default. */
        val PARAMETER = Regex("""^\s*(vararg )?val (\w+): [^=\n]+?( = .+)?,$""", RegexOption.MULTILINE)
    }
}
