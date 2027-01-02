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
package dev.buijs.rialto.core.profiles.mapping

import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.validation.CheckContext

/**
 * Checks that the values of each pair of one mapping entry correspond by their JSON form (M3.13, `RIALTO-P052`).
 *
 * **Pairs.** The pairs are those of [MappingPair]. A pair is not checked when it has a converter in each direction that
 * the entry declares, because the converter does the work. [MappingValueChecks] checks which members of two enums
 * correspond.
 *
 * **Unknown forms.** A pair is not checked either when the form of one side is unknown. The path may not exist in the
 * type, or an identity may not resolve.
 *
 * **Nested values.** A value object, entity, projection or union needs a mapping of its own (M4.1), which
 * [MappingNestedChecks] verifies.
 */
internal class MappingTypeChecks(
    private val context: CheckContext,
    entry: MappingEntry,
    own: MappingOwnEntries,
    private val pairs: List<MappingPair>,
) {
    private val source = entry.source
    private val target = entry.target
    private val contractForm = MappingContractForm(context.contract)
    private val nestedChecks = MappingNestedChecks(context, target, own, contractForm)

    fun run() {
        for (pair in pairs) {
            if (pair.unconverted.isNotEmpty()) {
                checkPair(pair)
            }
        }
    }

    private fun checkPair(pair: MappingPair) {
        val sourceForm = formOf(pair.source) ?: return
        val targetForm = formOf(pair.target) ?: return
        if (!MappingJsonForm.correspond(sourceForm, targetForm)) {
            context.error(
                code = Code.TYPE_MAPPING,
                message =
                    "'${pair.name}' of ${target.reference} is ${targetForm.describe()}, which does not " +
                        "correspond to ${sourceForm.describe()}, '${pair.sourceName}' of ${source.reference}",
                pointer = pair.pointer.text,
                hint = "Give both sides corresponding types, or let a converter or custom: true convert them",
                requirement = MappingMismatch.requirementOf(sourceForm, targetForm),
            )
        } else if (!MappingJsonForm.byIdentity(sourceForm, targetForm)) {
            // A reference that is sent as a scalar identity needs no mapping of its own.
            nestedChecks.check(pair)
        }
    }

    /**
     * Returns the form of the values at [end], or null when it cannot be resolved.
     *
     * This happens when the path does not exist, or when the identity of an entity does not resolve.
     */
    private fun formOf(end: MappingEnd): MappingJsonForm? =
        when (val side = end.side) {
            is MappingSide.External -> side.at(end.path)?.let(MappingJsonForm::of)
            is MappingSide.Internal -> contractForm.formOf(end.contractProperty)
        }
}
