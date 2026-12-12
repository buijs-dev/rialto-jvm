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

import dev.buijs.rialto.export.jvmsource.Sources
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.relativeTo
import kotlin.io.path.walk

/**
 * Tests the Kotlin parser against Kotlin nobody wrote for a test: every source of this repository.
 *
 * The compiler accepts these sources, so a form the parser cannot read shows up here, also when no test case was
 * thought up for it.
 */
class OwnSourcesTest {
    @Test
    fun `every Kotlin source of this repository reads`() {
        // given
        val files = ownSources()

        // when
        val unreadable = Sources(files).unreadable

        // then
        assertThat(files).hasSizeGreaterThan(200)
        assertThat(unreadable.map { it.path.relativeTo(ROOT).invariantSeparatorsPathString })
            .describedAs(unreadable.joinToString("\n") { "${it.path}:${it.line}: ${it.message}" })
            .isEmpty()
    }

    /** Returns the `.kt` files under `src` of every module. */
    private fun ownSources(): List<Path> =
        ROOT
            .listDirectoryEntries()
            .map { it.resolve("src") }
            .filter { it.isDirectory() }
            .flatMap { it.walk() }
            .filter { it.extension == "kt" }

    private companion object {
        /** The root of the repository: the parent of this module's directory, where Gradle runs its tests. */
        val ROOT: Path = Path.of("..").toAbsolutePath().normalize()
    }
}
