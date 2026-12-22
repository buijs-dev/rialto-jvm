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

import dev.buijs.rialto.core.api.index.TypeIndex.EnumForm
import dev.buijs.rialto.core.api.index.TypeIndex.IndexedClass
import dev.buijs.rialto.core.api.model.TypeDecl

/** Returns whether this class is an `enum class`, or a Java `enum`. */
internal fun ExportClass.isEnumClass(): Boolean = "enum" in declaration.modifiers

/** Returns the contract enum of this `enum class` or Java `enum`, with its constants as members. */
internal fun ExportClass.enumClass(): TypeDecl.Enum =
    TypeDecl.Enum(members = declaration.entries, description = description)

/** Returns the entry of this `enum class` or Java `enum` for the type index, where each member maps to its constant. */
internal fun ExportClass.enumClassIndexed(): IndexedClass =
    IndexedClass(
        className = located.qualified,
        enum = EnumForm.CONSTANTS,
        members = declaration.entries.associateWith { it },
    )
