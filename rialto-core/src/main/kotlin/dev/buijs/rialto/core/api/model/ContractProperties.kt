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

package dev.buijs.rialto.core.api.model

import dev.buijs.rialto.core.validation.ContractTypes

/**
 * Returns the properties of the type or shape [name] as validation resolves them.
 *
 * An entity or value object has its own properties. A projection has, for each path, the property the path ends at,
 * nullable when any property on the path is. A shape has those of the type it shapes, and a union the identity
 * properties its entity variants share. An enum has none, and neither has a union of value objects: that is known,
 * so the result is an empty map. The result is null when it cannot be told: for an unknown name, or for sources that
 * go round in a circle. A generator, or the export from code (C8.1), uses this to see a type as the checks see it.
 */
public fun Contract.propertiesOf(name: String): Map<String, Property>? = ContractTypes(this).propertiesOf(name)
