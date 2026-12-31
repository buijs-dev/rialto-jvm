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

package dev.buijs.rialto.core.schema

import dev.buijs.rialto.core.validation.InlineContract
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** Tests the findings of the JSON Schema of a contract (K1.7, `RIALTO-K002`). */
class ContractSchemaTest {
    @TempDir
    lateinit var work: Path

    private val contract by lazy { InlineContract(work) }

    @Test
    fun `two invalid types of different kinds each keep their own finding`() {
        // given
        val sections =
            """
            types:
              A: {kind: entity, identity: [id], properties: {id: {type: uuid}}, bogus: 1}
              B: {kind: enum, members: [a], bogus: 2}
            """

        // expect
        assertThat(contract.findings(sections)).containsExactly("RIALTO-K002 /types/A", "RIALTO-K002 /types/B")
    }

    @Test
    fun `a type of a known kind keeps its finding next to one of an unknown kind`() {
        // given
        val sections =
            """
            types:
              A: {kind: entity, identity: [id], properties: {id: {type: uuid}}, bogus: 1}
              AB: {kind: nope, members: [a]}
            """

        // when
        val findings = contract.findings(sections)

        // then
        assertThat(findings.filter { it == "RIALTO-K002 /types/A" }).hasSize(1)
        assertThat(findings).anyMatch { it.startsWith("RIALTO-K002 /types/AB") }
    }

    @Test
    fun `a number that no schema check can hold is one finding`() {
        // given
        val sections =
            """
            mappings: [{}]
            types:
              A: {kind: value, properties: {s: {type: string, minLength: 1e30}}}
            """

        // expect
        assertThat(contract.findings(sections)).containsExactly("RIALTO-K002 /types/A/properties/s/minLength")
    }

    @Test
    fun `an entry that says nothing of its value is one finding, which names each key that would (M2_11)`() {
        // given
        val sections =
            """
            types:
              A: {kind: value, properties: {s: {type: string}, t: {type: string}}}
            mappings:
              - {source: A, target: A, direction: toTarget, properties: {s: {}, t: {source: t, converter: {}}}}
            """

        // expect
        assertThat(contract.findings(sections)).containsExactly(
            "RIALTO-K002 /mappings/0/properties/s",
            "RIALTO-K002 /mappings/0/properties/t/converter",
        )
        assertThat(contract.messages(sections)).containsExactly(
            "one of these properties is required: 'source', 'custom', 'version', 'presence'",
            "one of these properties is required: 'toTarget', 'toSource'",
        )
    }

    @Test
    fun `findings are sorted by place, an index as a number`() {
        // given
        val valid = "  - {source: A, target: A, direction: both}\n"
        val invalid = "  - {source: A, target: A, direction: both, bogus: 1}\n"
        val sections =
            "types:\n  A: {kind: value, properties: {s: {type: string}}}\nmappings:\n" +
                valid.repeat(2) + invalid + valid.repeat(7) + invalid

        // expect
        assertThat(contract.findings(sections)).containsExactly("RIALTO-K002 /mappings/2", "RIALTO-K002 /mappings/10")
    }
}
