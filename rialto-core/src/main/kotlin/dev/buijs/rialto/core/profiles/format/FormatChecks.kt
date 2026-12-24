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

import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractChecks

/**
 * Checks the format of the contract itself, in every section.
 *
 * The JSON Schema checks the structure of each element on its own. It cannot see whether a name used in one place is
 * declared in another. These checks do, so the profile checks can look up a name without checking it again.
 *
 * **Findings.** The checks report:
 * - a reference to a contract element that does not resolve (K1.2, `RIALTO-K004`)
 * - an external reference `<source>#<location>` to a location that the loaded source does not have (`RIALTO-S002`)
 * - an external reference into a kind of source that its key does not accept (K1.13, `RIALTO-S007`)
 * - an external reference that reaches a `$ref` that a tool does not follow (K1.12, `RIALTO-S006`)
 * - a `jsonschema` source with an unsupported dialect (K1.14, `RIALTO-S008`)
 * - a name that is both a type and a shape (K1.3, `RIALTO-K005`)
 * - an invalid type expression (K2.12, `RIALTO-K006`)
 * - a binary without `maxSize` or inside a collection (K2.11, `RIALTO-P021`)
 *
 * **Structure.** Functions such as [typeReferences] and [typeExpressions] list what each section contains. The rules
 * judge that list. They are [FormatReferenceChecks], [FormatTypeExpressionChecks], [FormatPropertyPathChecks],
 * [FormatNameChecks] and [FormatDialectChecks].
 *
 * **Order.** Duplicate names are reported first. The sections follow one by one, from `types` to `sources`, so the
 * findings of one section stay together.
 */
internal object FormatChecks : ContractChecks {
    override fun run(context: CheckContext) {
        val contract = context.contract
        val references = FormatReferenceChecks(context)
        val expressions = FormatTypeExpressionChecks(context, references)
        val paths = FormatPropertyPathChecks(context)

        FormatNameChecks.run(context)

        contract.typeExpressions().forEach(expressions::check)
        contract.typeReferences().forEach(references::check)
        paths.projections()

        contract.shapeReferences().forEach(references::check)
        paths.shapes()

        contract.operationReferences().forEach(references::check)
        contract.eventReferences().forEach(references::check)
        contract.mappingReferences().forEach(references::check)
        contract.storageReferences().forEach(references::check)

        contract.viewReferences().forEach(references::check)
        contract.slotExpressions().forEach(expressions::check)
        contract.navigationReferences().forEach(references::check)

        contract.authReferences().forEach(references::check)
        contract.sourceReferences().forEach(references::check)
        FormatDialectChecks.run(context)
    }
}
