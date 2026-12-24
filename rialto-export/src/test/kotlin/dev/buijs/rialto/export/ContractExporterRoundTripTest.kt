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

import dev.buijs.rialto.core.contract.api.ContractValidator
import dev.buijs.rialto.core.contract.api.ContractWriter
import dev.buijs.rialto.core.diagnostics.api.Outcome
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.export.api.ContractExporter
import dev.buijs.rialto.io.api.relativePath
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** Tests that code written after a test contract of the specification exports that same contract (C8.2). */
class ContractExporterRoundTripTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `the domain test contract exports from its annotated types`() {
        // given
        val original = specContract("domain.yaml")

        // when
        val exported = exported(fixture("domain/Domain.kt"))

        // then
        assertThat(exported.types).isEqualTo(original.types)
    }

    @Test
    fun `the property rules test contract exports from its annotated types`() {
        // given
        val original = specContract("property-rules.yaml")

        // when
        val exported = exported(fixture("property-rules"))

        // then
        assertThat(exported.types).isEqualTo(original.types)
    }

    @Test
    fun `the domain test contract exports from its annotated Java records`() {
        // given
        val original = specContract("domain.yaml")

        // when
        val exported = exported(fixture("domain-java"))

        // then
        assertThat(exported.types).isEqualTo(original.types)
    }

    @Test
    fun `the property rules test contract exports from its annotated Java records`() {
        // given
        val original = specContract("property-rules.yaml")

        // when
        val exported = exported(fixture("property-rules-java"))

        // then
        assertThat(exported.types).isEqualTo(original.types)
    }

    @Test
    fun `the domain test contract exports from Kotlin and Java that name each other`() {
        // given
        val original = specContract("domain.yaml")

        // when
        val exported = exported(fixture("mixed"))

        // then
        assertThat(exported.types).isEqualTo(original.types)
    }

    @Test
    fun `a base with sources and mappings exports to a valid contract elsewhere, its sources relocated`() {
        // given: the contract without its types, as a base in a directory of its own
        val original = specContract("jsonschema-source.yaml")
        val base = work.resolve("base/base.rialto.yaml")
        ContractWriter.write(
            contract =
                original.copy(
                    types = emptyMap(),
                    sources =
                        original.sources.mapValues { (_, it) ->
                            it.copy(path = relativePath(base.parent, valid.resolve(it.path)))
                        },
                ),
            file = base,
        )

        val output = work.resolve("out/contract/jsonschema-source.rialto.yaml")

        // when
        val outcome = ContractExporter.export(listOf(fixture("jsonschema-source")), base, output)

        // then
        assertThat(outcome.diagnostics).isEmpty()
        val exported = outcome.valueOrFail()
        assertThat(exported.copy(sources = original.sources)).isEqualTo(original)
        assertThat(exported.sources.mapValues { (_, it) -> output.parent.resolve(it.path).normalize() })
            .isEqualTo(original.sources.mapValues { (_, it) -> valid.resolve(it.path).normalize() })
        assertThat(ContractValidator.validate(output)).isInstanceOf(Outcome.Ok::class.java)
    }

    private val spec = Path.of(javaClass.getResource("/rialto-spec")!!.toURI())
    private val valid = spec.resolve("examples/contracts/valid")

    private fun specContract(name: String): Contract =
        ContractValidator.validate(valid.resolve(name)).valueOrFail().contract

    /** Returns the contract that the annotated classes in [sources] export, without a base. */
    private fun exported(sources: Path): Contract =
        ContractExporter
            .build(listOf(sources), base = null)
            .valueOrFail()
            .contract

    private fun fixture(name: String): Path = Path.of(javaClass.getResource("/export/$name")!!.toURI())
}
