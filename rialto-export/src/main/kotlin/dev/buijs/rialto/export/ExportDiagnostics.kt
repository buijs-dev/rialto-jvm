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

import dev.buijs.rialto.core.api.diagnostics.Code
import dev.buijs.rialto.core.api.diagnostics.Diagnostic
import dev.buijs.rialto.core.api.diagnostics.Location
import dev.buijs.rialto.core.api.diagnostics.Severity

/**
 * Collects the findings of one export.
 *
 * The scan and the readers report here instead of handing lists up, so one run shows the author all mistakes it can
 * find at once. The export reads it at the end and hands the findings on in its outcome.
 */
internal class ExportDiagnostics {
    private val items = mutableListOf<Diagnostic>()

    val all: List<Diagnostic> get() = items.toList()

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
        hint: String,
    ) {
        items += Diagnostic(Severity.WARNING, code, message, location, hint)
    }
}
