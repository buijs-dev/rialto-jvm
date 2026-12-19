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

import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.model.TypeDecl

/**
 * Returns the discriminator of each union that [side] is a variant of.
 *
 * A variant need not declare its discriminator; when it does, its value is the constant of the variant (K2.8). In a
 * mapping that constant counts as covered (M2.8), and it is not a value that `members` could relate (M3.5).
 */
internal fun Contract.discriminatorsOf(side: MappingSide): Set<String> =
    types.values
        .filterIsInstance<TypeDecl.Union>()
        .filter { side.reference in it.variants.values }
        .map { it.discriminator }
        .toSet()
