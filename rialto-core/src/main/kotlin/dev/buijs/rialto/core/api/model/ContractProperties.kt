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
 * Returns the properties of the type or shape [name], as the checks of the validator see them.
 *
 * Where the properties come from depends on the kind of [name]:
 *
 * - An entity or a value object has the properties it declares.
 * - A projection has the property at the end of each of its paths. That property is nullable when any property on the
 *   path is nullable.
 * - A shape has all properties of its source type.
 * - A union has the identity properties that all its entity variants share.
 * - An enum has no properties, and neither does a union of value objects. The result is then an empty map.
 *
 * Returns null when the properties cannot be determined. That happens when [name] is unknown, or when sources refer to
 * each other in a circle.
 *
 * Generators and the export from code use this function to see a type as the checks see it (C8.1).
 */
public fun Contract.propertiesOf(name: String): Map<String, Property>? = ContractTypes(this).propertiesOf(name)
