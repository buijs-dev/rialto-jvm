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

package dev.buijs.rialto.core.diagnostics

import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.diagnostics.api.Diagnostic
import dev.buijs.rialto.core.diagnostics.api.Location
import dev.buijs.rialto.core.diagnostics.api.Outcome
import dev.buijs.rialto.core.diagnostics.api.Severity
import dev.buijs.rialto.core.diagnostics.api.hasErrors

/**
 * Collects the findings of one step.
 *
 * A set of checks, for example, makes many findings in a deep call tree. Such a step reports them here instead of
 * passing lists up. One run can then show the author every mistake it finds.
 *
 * The code that creates a collector also reads it, and passes the findings on in an [Outcome] or as a list.
 */
internal class Diagnostics {
    private val items = mutableListOf<Diagnostic>()

    val all: List<Diagnostic> get() = items.toList()

    val hasErrors: Boolean get() = items.hasErrors()

    fun add(diagnostic: Diagnostic) {
        items += diagnostic
    }

    fun error(
        code: Code,
        message: String,
        location: Location,
        hint: String? = null,
        requirement: String? = null,
    ) {
        items += Diagnostic(Severity.ERROR, code, message, location, hint, requirement)
    }

    fun warning(
        code: Code,
        message: String,
        location: Location,
        hint: String? = null,
    ) {
        items += Diagnostic(Severity.WARNING, code, message, location, hint)
    }
}
