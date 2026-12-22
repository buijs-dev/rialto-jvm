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

package dev.buijs.rialto.gradle

import dev.buijs.rialto.core.api.ContractValidator
import dev.buijs.rialto.core.api.diagnostics.Outcome
import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.security.MessageDigest
import java.util.HexFormat

/** Tests that a result from a real build cache is the same as what the task would have written. */
class BuildCacheFunctionalTest {
    @TempDir
    lateinit var project: File

    @Test
    fun `a bundle in another format is not the one of the cache`() {
        // given
        build("contract.set(file(\"contract.rialto.yaml\"))")
        write("contract.rialto.yaml", CONTRACT)
        run("rialtoBundle")
        val toJson = "tasks.rialtoBundle { output.set(layout.buildDirectory.file(\"rialto/bundled.json\")) }"

        // when
        build("contract.set(file(\"contract.rialto.yaml\"))", toJson)
        val json = run("rialtoBundle")
        project.resolve("build").deleteRecursively()
        val again = run("rialtoBundle")

        // then
        assertThat(json).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(again).isEqualTo(TaskOutcome.FROM_CACHE)
        assertThat(project.resolve("build/rialto/bundled.json").readText()).startsWith("{")
    }

    @Test
    fun `an export under another name is not the one of the cache, whose lock names the first`() {
        // given
        remote()
        write("src/Thing.kt", THING)
        write("base.rialto.yaml", REMOTE)
        write("base.rialto.lock", lock("base.rialto.yaml", URL))
        export("first.yaml")
        val first = run("rialtoExport")

        // when
        export("second.yaml")
        val second = run("rialtoExport")

        // then
        assertThat(listOf(first, second)).containsOnly(TaskOutcome.SUCCESS)
        assertThat(project.resolve("build/rialto/second.rialto.lock").readText()).contains("second.yaml")
        assertThat(run("rialtoValidate", "--offline")).isEqualTo(TaskOutcome.SUCCESS)
    }

    @Test
    fun `a run that changes the lock of the contract is not cached, and the one after it is`() {
        // given: the lock pins a source the contract no longer has, so a run writes the lock
        remote()
        build("contract.set(file(\"contract.rialto.yaml\"))")
        write("contract.rialto.yaml", REMOTE)
        val before = lock("contract.rialto.yaml", URL, "https://x.example/old.json")

        listOf("rialtoValidate", "rialtoBundle").forEach { task ->
            // when: the second run is as the first was, such as on another machine
            val outcomes =
                List(2) {
                    project.resolve("build").deleteRecursively()
                    write("contract.rialto.lock", before)
                    run(task)
                }

            val after = project.resolve("contract.rialto.lock").readText()
            run(task)
            project.resolve("build").deleteRecursively()

            // then
            assertThat(outcomes).containsOnly(TaskOutcome.SUCCESS)
            assertThat(after).contains(URL).doesNotContain("old.json")
            assertThat(run(task)).isEqualTo(TaskOutcome.FROM_CACHE)
        }
    }

    @Test
    fun `an export that changes the lock of the base is not cached`() {
        // given
        remote()
        write("src/Thing.kt", THING)
        write("base.rialto.yaml", REMOTE)
        export("contract.rialto.yaml")

        // when
        val outcomes =
            List(2) {
                project.resolve("build").deleteRecursively()
                write("base.rialto.lock", lock("base.rialto.yaml", URL, "https://x.example/old.json"))
                run("rialtoExport")
            }

        // then
        assertThat(outcomes).containsOnly(TaskOutcome.SUCCESS)
        assertThat(project.resolve("base.rialto.lock").readText()).doesNotContain("old.json")
    }

    @Test
    fun `a fragment that moves to another directory is another input`() {
        // given: an include that names the directory
        build("contract.set(file(\"contract.rialto.yaml\"))")
        write("contract.rialto.yaml", CONTRACT + "include: [parts/a/*.yaml]\n")
        write("parts/a/thing.yaml", "rialto: '1.0.0'\ntypes:\n  Size: {kind: enum, members: [small]}\n")
        val tasks = listOf("rialtoValidate", "rialtoBundle")
        tasks.forEach { assertThat(run(it)).isEqualTo(TaskOutcome.SUCCESS) }

        // when
        write("parts/b/thing.yaml", project.resolve("parts/a/thing.yaml").readText())
        project.resolve("parts/a").deleteRecursively()
        write("parts/a/other.yaml", "rialto: '1.0.0'\n")

        // then
        tasks.forEach { assertThat(run(it)).isEqualTo(TaskOutcome.SUCCESS) }
        assertThat(project.resolve("build/rialto/bundled.rialto.yaml").readText()).doesNotContain("Size")

        // when: every file keeps its name and its content
        write("contract.rialto.yaml", CONTRACT + "include: ['parts/**/*.yaml']\n")
        tasks.forEach { run(it) }
        write("parts/c/thing.yaml", project.resolve("parts/b/thing.yaml").readText())
        project.resolve("parts/b").deleteRecursively()

        // then
        tasks.forEach { assertThat(run(it)).isEqualTo(TaskOutcome.SUCCESS) }
    }

    @Test
    fun `an export that changed nothing comes from the cache and is valid`() {
        // given
        write("src/Thing.kt", THING)
        write("base.rialto.yaml", CONTRACT)
        export("contract.rialto.yaml")
        run("rialtoExport")

        // when
        project.resolve("build").deleteRecursively()
        val outcome = run("rialtoExport")

        // then
        val exported = project.resolve("build/rialto/contract.rialto.yaml").toPath()
        assertThat(outcome).isEqualTo(TaskOutcome.FROM_CACHE)
        assertThat(ContractValidator.validate(exported)).isInstanceOf(Outcome.Ok::class.java)
    }

    /**
     * Runs [task] and returns its outcome.
     *
     * The run uses the build cache of this test and the Rialto cache that [remote] fills.
     */
    private fun run(
        task: String,
        vararg arguments: String,
    ): TaskOutcome? =
        GradleRunner
            .create()
            .withProjectDir(project)
            .withPluginClasspath()
            .withArguments(task, "--build-cache", "-Drialto.cache=${project.resolve("sources")}", *arguments)
            .build()
            .task(":$task")
            ?.outcome

    private fun write(
        name: String,
        text: String,
    ) = project.resolve(name).also { it.parentFile.mkdirs() }.writeText(text)

    /** Writes a build with its own build cache, the settings [rialto] of the extension, and [more]. */
    private fun build(
        rialto: String,
        more: String = "",
    ) {
        write(
            "settings.gradle.kts",
            "rootProject.name = \"sample\"\nbuildCache { local { directory = file(\"build-cache\") } }\n",
        )
        write("build.gradle.kts", "plugins { id(\"dev.buijs.rialto\") }\nrialto { $rialto }\n$more\n")
    }

    /** Writes a build that exports to [output] in `build/rialto`. */
    private fun export(output: String) =
        build(
            "exportSources.from(\"src\"); exportBase.set(file(\"base.rialto.yaml\")); " +
                "exportOutput.set(layout.buildDirectory.file(\"rialto/$output\"))",
        )

    /** Puts the document at [URL] in the cache of Rialto, so no run needs the network. */
    private fun remote() = write("sources/sha256/$HASH/api.json", API)

    /** Returns the text of a lock of [contract] that pins each of [urls] to the document that [remote] caches. */
    private fun lock(
        contract: String,
        vararg urls: String,
    ) = "contract: $contract\nsources:\n" + urls.joinToString("") { "  \"$it\": \"$HASH\"\n" }

    private companion object {
        const val URL = "https://x.example/api.json"
        const val API = """{"openapi": "3.1.0"}"""
        const val CONTRACT = "rialto: '1.0.0'\ninfo: {name: x, version: 1.0.0}\n"
        const val REMOTE =
            CONTRACT + "sources:\n  api: {kind: openapi, path: '$URL', version: 1.0.0, status: current}\n"
        const val THING =
            "import dev.buijs.rialto.annotations.*\nimport java.util.UUID\n\n" +
                "@Entity(aggregateRoot = true)\ndata class Thing(@Identity val id: UUID)\n"

        val HASH: String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(API.toByteArray()))
    }
}
