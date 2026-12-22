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

package dev.buijs.rialto.core.document

import tools.jackson.databind.JsonNode

/**
 * Returns this node as a finding shows it.
 *
 * A string is in single quotes, and any other value is JSON.
 */
internal fun JsonNode.shortText(): String = if (isString) "'${asString()}'" else toString()

/**
 * Returns the text of a string node, or null for any other value.
 *
 * Other values can occur even where the schema only allows a string, because the schema may not have been checked yet.
 */
internal fun JsonNode.textOrNull(): String? = if (isString) asString() else null
