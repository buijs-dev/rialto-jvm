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
import dev.buijs.rialto.core.diagnostics.Diagnostics
import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.diagnostics.api.Diagnostic
import dev.buijs.rialto.core.document.api.LocatedDocument
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.profiles.format.FormatChecks
import dev.buijs.rialto.core.sources.api.Sources

/**
 * What a set of checks reads, and where it reports its findings.
 *
 * A rule needs three views of the same contract, which is already valid against the JSON Schema:
 * - the typed [contract], to reason about
 * - the [document], to find the file and line of a finding
 * - the loaded [sources], to follow references into OpenAPI, AsyncAPI, JSON Schema and SQL
 *
 * Checks report only through this class, so every finding has a position. The code that runs the checks reads the
 * findings from [diagnostics] afterward.
 */
internal class CheckContext(
    val contract: Contract,
    val document: LocatedDocument,
    val sources: Sources,
) {
    private val collected = Diagnostics()

    /** Every finding the checks reported so far, in the order they were reported. */
    val diagnostics: List<Diagnostic>
        get() = collected.all

    /** Reports an error at the element [pointer] refers to, located at the file and line it was read from. */
    fun error(
        code: Code,
        message: String,
        pointer: String,
        hint: String? = null,
        requirement: String? = null,
    ) = collected.error(code, message, document.locate(pointer), hint, requirement)
}

/**
 * One set of checks over the contract model, run after the JSON Schema.
 *
 * There are two kinds of set. [FormatChecks] checks the format itself, such as references, names, sources and type
 * expressions (K1.2, K1.3, K1.12 to K1.14, K2.12). The other sets each hold the rules of one profile and are listed in
 * [ContractValidator.checks].
 *
 * A set only reports findings. It does not read files or decide whether the run fails, which keeps the rules of the
 * specification apart from the plumbing.
 */
internal fun interface ContractChecks {
    /**
     * Checks the contract of [context] and reports every finding to [context]. An invalid contract never causes an
     * exception.
     */
    fun run(context: CheckContext)

    /** Whether the checks read the sources. If so, they only run when every source loaded without error. */
    val needsSources: Boolean get() = false
}
