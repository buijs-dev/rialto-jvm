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

import dev.buijs.rialto.core.api.ContractValidator
import dev.buijs.rialto.core.api.diagnostics.Code
import dev.buijs.rialto.core.api.diagnostics.Diagnostic
import dev.buijs.rialto.core.api.document.LocatedDocument
import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.sources.Sources
import dev.buijs.rialto.core.diagnostics.Diagnostics
import dev.buijs.rialto.core.profiles.format.FormatChecks

/**
 * The input of a set of checks and the place where they report: a contract that is valid against the JSON Schema.
 *
 * It bundles the three views of one contract that a rule needs: the typed [contract] to reason about, the [document]
 * to point a finding at the right file and line, and the loaded [sources] to follow references into OpenAPI,
 * AsyncAPI, JSON Schema and SQL. Checks only report through it, so every finding gets a position. Whoever runs the
 * checks reads the findings from [diagnostics] afterward.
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
 * A set is either the checks of the format itself ([FormatChecks]: references, names, sources and type expressions;
 * K1.2, K1.3, K1.12 to K1.14, K2.12) or the rules of one profile; each profile adds its set to
 * [ContractValidator.checks]. A set only looks at the model and reports findings; it does not read files or decide
 * whether the run fails. That keeps the rules of the specification apart from the plumbing.
 */
internal fun interface ContractChecks {
    /** Checks the contract of [context] and reports every finding to it; never throws for an invalid contract. */
    fun run(context: CheckContext)

    /** Whether the checks read the sources; if so, they only run when every source loaded without error. */
    val needsSources: Boolean get() = false
}
