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

package dev.buijs.rialto.core.profiles.format

import dev.buijs.rialto.core.contract.api.ContractValidator
import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.resourcePath
import dev.buijs.rialto.core.validation.Pointer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DynamicTest
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode
import tools.jackson.module.kotlin.treeToValue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText

/**
 * One change to the Shipment example and the finding it must give.
 *
 * @property pointer the location that is changed
 * @property value the new value at [pointer]
 * @property code the code of the finding
 * @property at the location of the finding, by default the changed [pointer]
 */
internal data class Case(
    val pointer: String,
    val value: Any,
    val code: Code,
    val at: String = pointer,
    /**
     * Whether the finding only has to come first, because the change also causes other findings with the same [code].
     *
     * For example: a table that does not exist also leaves its columns unresolved.
     */
    val first: Boolean = false,
)

/** Returns a change that leaves a name unresolved (`RIALTO-K004`). */
internal fun ref(
    pointer: String,
    value: Any = "Nope",
    at: String = pointer,
) = Case(pointer = pointer, value = value, code = Code.UNRESOLVED_REFERENCE, at = at)

/** Returns a change that points at a location that does not exist in the source (`RIALTO-S002`). */
internal fun external(
    pointer: String,
    value: Any,
    at: String = pointer,
) = Case(pointer = pointer, value = value, code = Code.SOURCE_REFERENCE, at = at)

/**
 * The Shipment example from the test resources, which uses the whole format.
 *
 * Each test changes the contract in a few places, writes it to [work] and validates the result. The sources of the
 * example are copied to [work] on first use.
 */
internal class ShipmentExample(
    private val work: Path,
) {
    private val shipment = resourcePath("/shipment")

    private val original: ObjectNode by lazy {
        listOf("openapi.json", "openapi-v1.json", "asyncapi.json", "schema.sql").forEach {
            Files.copy(shipment.resolve(it), work.resolve(it))
        }

        ContractMapper.yaml.readTree(shipment.resolve("shipment.rialto.yaml").toFile()).asObject()
    }

    private var written = 0

    /**
     * Returns the code and pointer of each finding after [changes] to the example.
     *
     * @param changes the new values, by the pointer of the place to change
     */
    fun findings(changes: Map<String, Any>): List<Pair<Code, String>> {
        val document = original.deepCopy()
        changes.forEach { (pointer, value) ->
            set(root = document, pointer = pointer, value = ContractMapper.json.valueToTree(value))
        }

        val file = work.resolve("case-${written++}.rialto.yaml")
        file.writeText(ContractMapper.yaml.writeValueAsString(document))
        return ContractValidator.validate(file).diagnostics.map { it.code to it.location.pointer }
    }

    /**
     * Returns one test per case, which checks that the change gives the finding of the case and nothing else.
     *
     * A case with [Case.first] may give more findings after its own. Those must have the same code and lie under the
     * same parent.
     */
    fun invalid(cases: List<Case>): List<DynamicTest> =
        cases.map { case ->
            DynamicTest.dynamicTest("${case.pointer} = ${case.value}") {
                // when
                val found = findings(mapOf(case.pointer to case.value))

                // then
                if (case.first) {
                    val parent = case.at.substringBeforeLast('/')
                    assertThat(found.first()).isEqualTo(case.code to case.at)
                    assertThat(found).allMatch { it.first == case.code && it.second.startsWith(parent) }
                } else {
                    assertThat(found).containsExactly(case.code to case.at)
                }
            }
        }

    /** Returns one test per set of changes, which checks that the example stays valid. */
    fun valid(changes: List<Map<String, Any>>): List<DynamicTest> =
        changes.map { change ->
            DynamicTest.dynamicTest(change.keys.joinToString()) {
                assertThat(findings(change)).isEmpty()
            }
        }

    /** Sets [value] at [pointer], and adds the last segment when that key does not exist yet. */
    private fun set(
        root: JsonNode,
        pointer: String,
        value: JsonNode,
    ) {
        val parent = root.at(pointer.substringBeforeLast('/'))
        val key = pointer.substringAfterLast('/').replace("~1", "/").replace("~0", "~")
        when (parent) {
            is ObjectNode -> parent.set(key, value)
            is ArrayNode -> parent.set(key.toInt(), value)
            else -> error("No parent for $pointer")
        }
    }
}

/**
 * Returns the contract model of [sections], without validating it.
 *
 * @param sections the YAML that follows the required `rialto` and `info` sections
 */
internal fun contractOf(sections: String): Contract =
    ContractMapper.json.treeToValue<Contract>(
        ContractMapper.yaml.readTree("rialto: '1.0.0'\ninfo: {name: test, version: 1.0.0}\n" + sections.trimIndent()),
    )

/** Returns a name reference at [pointer], as a section lists it. */
internal fun nameAt(
    kind: ReferenceKind,
    name: String,
    pointer: String,
) = Reference.Name(kind = kind, name = name, pointer = Pointer(pointer))

/** Returns an external reference at [pointer] into a source that [use] accepts, by default an SQL source. */
internal fun externalAt(
    reference: String,
    pointer: String,
    use: ReferenceSourceUse = ReferenceSourceUse.SQL,
) = Reference.External(reference = reference, pointer = Pointer(pointer), use = use)
