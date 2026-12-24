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

package dev.buijs.rialto.core.model.api

import com.fasterxml.jackson.annotation.JsonIgnore
import dev.buijs.rialto.core.model.ContractKeys

/**
 * The menu of the application (U5.9).
 *
 * The view [home] is shown first. The menu entries are divided over a [primary] and a [secondary] menu.
 */
public data class Navigation(
    val home: String? = null,
    val primary: List<NavigationEntry> = emptyList(),
    val secondary: List<NavigationEntry> = emptyList(),
) {
    /** Both menus by their key, `primary` first. */
    @get:JsonIgnore
    val menus: List<Pair<String, List<NavigationEntry>>>
        get() = listOf(ContractKeys.PRIMARY to primary, ContractKeys.SECONDARY to secondary)
}

/**
 * One menu entry, which opens a [view].
 *
 * @property icon a reference to the icon
 * @property label a reference to the label
 * @property badge the operation that supplies the count shown at the entry
 */
public data class NavigationEntry(
    val view: String,
    val icon: String? = null,
    val label: String? = null,
    val badge: String? = null,
)
