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
 * Each entry gets these checks:
 * - [MappingNameChecks] checks that the names exist.
 * - [MappingCoverageChecks] checks that required properties are covered.
 * - [MappingUnnamedChecks] checks that the entry names each property of both sides.
 * - [MappingPresenceChecks] checks the presence flags.
 * - [MappingValueChecks] checks which enum members correspond.
 * - [MappingUnionChecks] checks which union variants correspond.
 * - [MappingNullChecks] checks that no null goes to a property without room for it.
 * - [MappingTypeChecks] checks that the JSON forms of the values correspond.
 *
 * The checks only run on a contract without errors in its format. Both sides of each entry therefore resolve, and an
 * external side is a schema in a loaded source.
 */
internal object MappingChecks : ContractChecks {
    /** Always true, because an external side is a schema that must be loaded from a source first. */
    override val needsSources: Boolean = true

    override fun run(context: CheckContext) {
        val own = MappingOwnEntries(context)
        context.contract.mappings.forEachIndexed { index, mapping ->
            val source = MappingSide.of(mapping.source, context.contract, context.sources)
            val target = MappingSide.of(mapping.target, context.contract, context.sources)
            val at = Pointer.of(ContractKeys.MAPPINGS, index)
            val entry = MappingEntry(mapping, source, target, at, context.contract)
            MappingNameChecks(context, entry).run()
            val uncovered = MappingUncovered(entry, context.contract)
            MappingCoverageChecks(context, entry, uncovered).run()
            MappingUnnamedChecks(context, entry, uncovered).run()
            MappingPresenceChecks(context, entry).run()
            val pairs = MappingPair.of(entry)
            MappingValueChecks(context, pairs).run()
            MappingUnionChecks(context, entry, own).run()
            MappingNullChecks(context, pairs).run()
            MappingTypeChecks(context, entry, own, pairs).run()
        }
    }
}
