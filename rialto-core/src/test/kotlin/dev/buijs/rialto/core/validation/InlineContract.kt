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

package dev.buijs.rialto.core.validation

import dev.buijs.rialto.core.contract.api.ContractValidator
import dev.buijs.rialto.core.diagnostics.api.Diagnostic
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DynamicTest
import java.nio.file.Path
import kotlin.io.path.writeText

/**
 * Writes small contracts to [work] and validates each one as a whole contract.
 *
 * Every contract starts with the same `rialto` and `info`, followed by the sections of the test. The source [files]
 * that it reads are written next to it.
 */
internal class InlineContract(
    private val work: Path,
    private val files: Map<String, String> = emptyMap(),
) {
    private var written = 0

    /** Returns each finding of the contract with [sections], as `<code> <pointer>`. */
    fun findings(sections: String): List<String> = diagnostics(sections).map { "${it.code.id} ${it.location.pointer}" }

    /** Returns the requirement that each finding of the contract with [sections] names. */
    fun requirements(sections: String): List<String> = diagnostics(sections).map { it.requirement }

    /** Returns the message of each finding of the contract with [sections]. */
    fun messages(sections: String): List<String> = diagnostics(sections).map { it.message }

    private fun diagnostics(sections: String): List<Diagnostic> {
        files.forEach { (name, text) -> work.resolve(name).writeText(text) }
        val file = work.resolve("case-${written++}.rialto.yaml")
        file.writeText("rialto: '1.0.0'\ninfo: {name: test, version: 1.0.0}\n" + sections.trimIndent())
        return ContractValidator.validate(file).diagnostics
    }

    /**
     * Returns one test for each case.
     *
     * @param cases the sections of each contract, with exactly the findings it must give, in order
     */
    fun cases(cases: Map<String, List<String>>): List<DynamicTest> =
        cases.entries.mapIndexed { index, (sections, expected) ->
            DynamicTest.dynamicTest("$index: ${sections.trimIndent().lines().first()}") {
                assertThat(findings(sections)).containsExactlyElementsOf(expected)
            }
        }
}
