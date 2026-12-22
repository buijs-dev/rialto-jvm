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

import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class RialtoPluginFunctionalTest {
    @TempDir
    lateinit var project: File

    private val contracts = testContracts()

    /** Writes a project with all test contracts, of which [contract] is the contract of the project. */
    private fun setup(contract: String) {
        contracts.copyRecursively(project.resolve("contracts"), overwrite = true)
        project.resolve("settings.gradle.kts").writeText("rootProject.name = \"sample\"\n")
        project.resolve("build.gradle.kts").writeText(
            """
            plugins {
                id("dev.buijs.rialto")
            }

            rialto {
                contract.set(file("contracts/$contract"))
            }
            """.trimIndent(),
        )
    }

    private fun runner(vararg arguments: String) =
        GradleRunner
            .create()
            .withProjectDir(project)
            .withPluginClasspath()
            .withArguments(*arguments, "--stacktrace")

    @Test
    fun `validates a contract over several files, and is up to date the second time`() {
        // given
        setup("valid/fragments/contract.rialto.yaml")

        // when
        val first = runner("rialtoValidate").build().task(":rialtoValidate")?.outcome
        val second = runner("rialtoValidate").build().task(":rialtoValidate")?.outcome

        // then
        assertThat(first).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(second).isEqualTo(TaskOutcome.UP_TO_DATE)
    }

    @Test
    fun `fails on an invalid contract with its diagnostic`() {
        // given
        setup("invalid/unknown-type.yaml")

        // when
        val result = runner("rialtoValidate").buildAndFail()

        // then
        assertThat(result.output).contains("error[RIALTO-K004]").contains("Rialto found 1 error(s)")
    }

    @Test
    fun `revalidates when a fragment changes`() {
        // given
        setup("valid/fragments/contract.rialto.yaml")
        runner("rialtoValidate").build()
        val fragment = project.resolve("contracts/valid/fragments/parts/thing.rialto.yaml")

        // when
        fragment.writeText(fragment.readText().replace("uuid", "Missing"))

        // then
        assertThat(runner("rialtoValidate").buildAndFail().output).contains("error[RIALTO-K004]")
    }

    @Test
    fun `sees a new fragment that the include matches, also when it reuses the configuration cache`() {
        // given
        setup("valid/fragments/contract.rialto.yaml")
        runner("rialtoValidate", "--configuration-cache").build()

        // when: a new fragment refers to a type that is not there
        project
            .resolve("contracts/valid/fragments/parts/more.rialto.yaml")
            .writeText("rialto: \"1.0.0\"\ntypes:\n  More: {kind: value, properties: {x: {type: Missing}}}\n")
        val result = runner("rialtoValidate", "--configuration-cache").buildAndFail()

        // then
        assertThat(result.output).contains("Reusing configuration cache.").contains("error[RIALTO-K004]")
    }

    @Test
    fun `bundles a contract over several files into one document`() {
        // given
        setup("valid/fragments/contract.rialto.yaml")

        // when
        runner("rialtoBundle").build()

        // then
        val bundled = project.resolve("build/rialto/bundled.rialto.yaml").readText()
        assertThat(bundled).contains("rialto:").doesNotContain("include")
    }

    @Test
    fun `updates the sources of a contract without remote sources`() {
        // given
        setup("valid/minimal.yaml")

        // when
        val result = runner("rialtoSourcesUpdate").build()

        // then
        assertThat(result.output).contains("0 remote source(s) updated")
    }

    @Test
    fun `a build without a contract fails with the settings that give one, not with a property of the task`() {
        // given
        project.resolve("settings.gradle.kts").writeText("rootProject.name = \"sample\"\n")
        project.resolve("build.gradle.kts").writeText("plugins { id(\"dev.buijs.rialto\") }\n")

        listOf("rialtoValidate", "rialtoBundle", "rialtoSourcesUpdate").forEach { task ->
            // when
            val result = runner(task).buildAndFail()

            // then
            assertThat(result.output)
                .contains("set rialto.contract, or rialto.exportSources")
                .doesNotContain("property '")
        }
    }

    @Test
    fun `updates no sources offline, and none of an export without a base`() {
        // given
        setup("valid/minimal.yaml")

        // expect
        assertThat(runner("rialtoSourcesUpdate", "--offline").buildAndFail().output)
            .contains("it cannot run with --offline")

        // given
        project.resolve("build.gradle.kts").writeText(
            "plugins { id(\"dev.buijs.rialto\") }\nrialto { exportSources.from(\"src\") }\n",
        )

        // expect
        assertThat(runner("rialtoSourcesUpdate", "--configuration-cache").build().output)
            .contains("No remote sources to update: the export has no base contract (rialto.exportBase)")
    }

    @Test
    fun `validates a contract exported from annotated code, and is up to date the second time`() {
        // given
        project.resolve("settings.gradle.kts").writeText("rootProject.name = \"sample\"\n")
        project.resolve("src/main/kotlin").mkdirs()
        project.resolve("src/main/kotlin/Thing.kt").writeText(
            "import dev.buijs.rialto.annotations.*\nimport java.util.UUID\n\n" +
                "@Entity(aggregateRoot = true)\ndata class Thing(@Identity val id: UUID)\n",
        )
        project.resolve("build.gradle.kts").writeText(
            """
            plugins {
                id("dev.buijs.rialto")
            }

            rialto {
                exportSources.from("src/main/kotlin")
            }
            """.trimIndent(),
        )

        // when
        val first = runner("rialtoValidate").build()
        val second = runner("rialtoValidate").build()

        // then
        assertThat(first.task(":rialtoExport")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(first.task(":rialtoValidate")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(second.task(":rialtoExport")?.outcome).isEqualTo(TaskOutcome.UP_TO_DATE)
        assertThat(second.task(":rialtoValidate")?.outcome).isEqualTo(TaskOutcome.UP_TO_DATE)
        assertThat(project.resolve("build/rialto/contract.rialto.yaml").readText()).contains("Thing:")
        assertThat(project.resolve("build/rialto/contract.jvm.json").readText()).contains("\"class\" : \"Thing\"")
    }

    @Test
    fun `validates a contract exported from annotated Java and Kotlin sources that name each other`() {
        // given
        project.resolve("settings.gradle.kts").writeText("rootProject.name = \"sample\"\n")
        project.resolve("src/main/java").mkdirs()
        project.resolve("src/main/kotlin").mkdirs()
        project.resolve("src/main/java/Thing.java").writeText(
            "import dev.buijs.rialto.annotations.*;\nimport java.util.UUID;\n\n" +
                "@Entity(aggregateRoot = true)\npublic record Thing(@Identity UUID id, Code code) {}\n",
        )
        project.resolve("src/main/kotlin/Code.kt").writeText(
            "import dev.buijs.rialto.annotations.*\n\n@ValueObject\nvalue class Code(val value: String)\n",
        )
        project.resolve("build.gradle.kts").writeText(
            """
            plugins {
                id("dev.buijs.rialto")
            }

            rialto {
                exportSources.from("src/main/kotlin", "src/main/java")
            }
            """.trimIndent(),
        )

        // when
        val result = runner("rialtoValidate").build()

        // then
        assertThat(result.task(":rialtoExport")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(result.task(":rialtoValidate")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(project.resolve("build/rialto/contract.rialto.yaml").readText())
            .contains("Thing:", "Code:", "wraps: string")
    }

    @Test
    fun `a finding of the export names its source from the project, also from the configuration cache`() {
        // given: two files of one name
        project.resolve("settings.gradle.kts").writeText("rootProject.name = \"sample\"\n")
        listOf("billing", "shipping").forEach { name ->
            project.resolve("src/main/kotlin/$name").mkdirs()
            project.resolve("src/main/kotlin/$name/Address.kt").writeText(
                "package $name\n\nimport dev.buijs.rialto.annotations.*\n\n@ValueObject\ndata class ${name.uppercase()}(val a: Missing)\n",
            )
        }

        project.resolve("build.gradle.kts").writeText(
            """
            plugins {
                id("dev.buijs.rialto")
            }

            rialto {
                exportSources.from("src/main/kotlin")
            }
            """.trimIndent(),
        )

        // expect
        repeat(2) {
            assertThat(runner("rialtoExport", "--configuration-cache").buildAndFail().output).contains(
                " src/main/kotlin/billing/Address.kt:6:",
                " src/main/kotlin/shipping/Address.kt:6:",
            )
        }
    }

    @Test
    fun `a task of the build itself tracks the contract it names`() {
        // given: a task on another contract than that of the extension
        setup("valid/minimal.yaml")
        project.resolve("build.gradle.kts").appendText(
            """

            tasks.register<dev.buijs.rialto.gradle.api.task.ValidateTask>("validateOther") {
                contract.set(file("contracts/valid/fragments/contract.rialto.yaml"))
                marker.set(layout.buildDirectory.dir("other"))
            }
            """.trimIndent(),
        )
        val fragment = project.resolve("contracts/valid/fragments/parts/thing.rialto.yaml")
        assertThat(runner("validateOther").build().task(":validateOther")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(runner("validateOther").build().task(":validateOther")?.outcome).isEqualTo(TaskOutcome.UP_TO_DATE)

        // when
        fragment.writeText(fragment.readText().replace("uuid", "Missing"))

        // then
        assertThat(runner("validateOther").buildAndFail().output).contains("error[RIALTO-K004]")
    }

    @Test
    fun `works on the oldest Gradle it supports`() {
        // given
        setup("valid/fragments/contract.rialto.yaml")

        // when
        val result = runner("rialtoValidate", "rialtoBundle").withGradleVersion(OLDEST_GRADLE).build()

        // then
        assertThat(result.task(":rialtoValidate")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(result.task(":rialtoBundle")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
    }

    @Test
    fun `exports an empty contract from sources without a Kotlin or Java file, also with the configuration cache`() {
        // given
        project.resolve("settings.gradle.kts").writeText("rootProject.name = \"sample\"\n")
        project.resolve("src/main/kotlin").mkdirs()
        project.resolve("build.gradle.kts").writeText(
            """
            plugins {
                id("dev.buijs.rialto")
            }

            rialto {
                exportSources.from("src/main/kotlin")
            }
            """.trimIndent(),
        )

        // when
        val first = runner("rialtoValidate", "--configuration-cache").build()
        val second = runner("rialtoValidate", "--configuration-cache").build()

        // then
        assertThat(first.task(":rialtoExport")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(first.task(":rialtoValidate")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(second.output).contains("Reusing configuration cache.")
        assertThat(second.task(":rialtoValidate")?.outcome).isEqualTo(TaskOutcome.UP_TO_DATE)
        assertThat(project.resolve("build/rialto/contract.rialto.yaml").readText()).contains("name: exported")
    }

    private companion object {
        /** The oldest Gradle that runs on Java 25, the version the plugin is compiled for. The README names it too. */
        const val OLDEST_GRADLE = "9.1.0"
    }
}
