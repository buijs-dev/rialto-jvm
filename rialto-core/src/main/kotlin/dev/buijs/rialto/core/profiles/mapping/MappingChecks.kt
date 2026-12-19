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

import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractChecks
import dev.buijs.rialto.core.validation.Pointer

/**
 * Runs the checks of the mapping profile (M) on each entry of `mappings`.
 *
 * Per entry these check its names ([MappingNameChecks]), its coverage ([MappingCoverageChecks]), its presence flags
 * ([MappingPresenceChecks]), the enum members and union variants that correspond only as declared
 * ([MappingValueChecks], [MappingUnionChecks]), the nulls the input admits where the output has no room for them ([MappingNullChecks]),
 * and values whose JSON forms do not correspond ([MappingTypeChecks]). They run on a contract whose format checks
 * found no error, so both sides of each entry resolve, an external side to a schema in a loaded source. The mappings
 * of their own (M4.1) are read once, for every entry.
 */
internal object MappingChecks : ContractChecks {
    /** True: an external side is a schema in a source, so the mapping checks wait for the sources to load. */
    override val needsSources: Boolean = true

    override fun run(context: CheckContext) {
        val own = MappingOwnEntries(context)
        context.contract.mappings.forEachIndexed { index, mapping ->
            val source = MappingSide.of(mapping.source, context.contract, context.sources)
            val target = MappingSide.of(mapping.target, context.contract, context.sources)
            val entry = MappingEntry(mapping, source, target, Pointer.of(ContractKeys.MAPPINGS, index))
            MappingNameChecks(context, entry).run()
            MappingCoverageChecks(context, entry).run()
            MappingPresenceChecks(context, entry).run()
            MappingValueChecks(context, entry).run()
            MappingUnionChecks(context, entry, own).run()
            val pairs = MappingPair.of(context.contract, entry)
            MappingNullChecks(context, pairs).run()
            MappingTypeChecks(context, entry, own, pairs).run()
        }
    }
}
