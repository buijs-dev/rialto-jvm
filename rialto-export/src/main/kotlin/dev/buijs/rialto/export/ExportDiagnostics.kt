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
 * The scan and the readers report their findings here and then continue, so one run shows the author as many mistakes
 * as possible. At the end, the export returns the findings in its outcome.
 */
internal class ExportDiagnostics {
    /** The findings without duplicates. A mistake in a superclass is found once per subclass, but is reported once. */
    private val items = linkedSetOf<Diagnostic>()

    val all: List<Diagnostic> get() = items.toList()

    fun error(
        code: Code,
        message: String,
        location: Location,
        hint: String? = null,
    ) {
        items += Diagnostic(Severity.ERROR, code, message, location, hint)
    }

    /**
     * Reports [message] about [declared] as `RIALTO-E003`.
     *
     * The finding points at the line of [parameter], or at the class when [parameter] is null.
     */
    fun invalid(
        declared: ExportClass,
        message: String,
        hint: String? = null,
        parameter: String? = null,
    ) = error(
        code = Code.ANNOTATION_ARGUMENT,
        message = message,
        location = declared.location(parameter),
        hint = hint,
    )

    fun warning(
        code: Code,
        message: String,
        location: Location,
        hint: String,
    ) {
        items += Diagnostic(Severity.WARNING, code, message, location, hint)
    }
}
