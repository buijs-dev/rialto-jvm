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

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonValue
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import tools.jackson.databind.JsonNode

/** One field of a view, with how it is shown and changed. */
public data class ViewField(
    val edit: String? = null,
    val partial: Boolean = false,
    val hidden: String? = null,
    val disabled: String? = null,
    val component: String? = null,
    val label: String? = null,

    /** The conditions under which the field is shown (U3.11). */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val visibleWhen: Map<String, JsonNode> = emptyMap(),

    /** The conditions under which the field can be changed (U3.11). */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val enabledWhen: Map<String, JsonNode> = emptyMap(),

    /** The view the value links to (U5.11). */
    val link: String? = null,

    /** The elements from which the user chooses the referenced entity (U2.11). */
    val options: ViewFieldOptions? = null,
)

/** The elements of [operation] from which a user can choose, each shown by the value at its [label] path (U2.11). */
public data class ViewFieldOptions(
    val operation: String,
    val label: String,
)

/** Something a user can do in a view, which performs [operation]. */
public data class ViewAction(
    val operation: String,
    val confirm: Boolean = false,
    val pending: String? = null,

    /** What the client does when the action has succeeded. */
    val after: ViewAfter? = null,

    /** Per JSON Pointer in the request body, the fixed value the action sends there (U3.9). */
    @get:JsonInclude(value = JsonInclude.Include.NON_EMPTY, content = JsonInclude.Include.ALWAYS)
    val values: Map<String, JsonNode> = emptyMap(),

    /** The conditions under which the action is shown (U3.11). */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val visibleWhen: Map<String, JsonNode> = emptyMap(),

    /** The conditions under which the action can be triggered (U3.11). */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val enabledWhen: Map<String, JsonNode> = emptyMap(),

    /** For a row action, the source of each operation parameter, written `route.<name>` or `row.<path>` (U3.10). */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val parameters: Map<String, String> = emptyMap(),
)

/**
 * What a client does when an action has succeeded.
 *
 * A contract writes `reload` ([Reload]), `reset` ([Reset]) or an object with the view to open ([Navigate]).
 */
public sealed class ViewAfter {
    /** Loads the data of the view again. */
    public data object Reload : ViewAfter()

    /** Puts the view back in its first state. */
    public data object Reset : ViewAfter()

    /** Opens the view [navigate]. */
    public data class Navigate(
        val navigate: String,
    ) : ViewAfter()

    @JsonValue
    internal fun toJson(): Any =
        when (this) {
            is Reload -> ContractValues.RELOAD
            is Reset -> ContractValues.RESET
            is Navigate -> mapOf(ContractKeys.NAVIGATE to navigate)
        }

    public companion object {
        @JvmStatic
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        public fun of(node: JsonNode): ViewAfter =
            when {
                node.isObject -> Navigate(node.path(ContractKeys.NAVIGATE).asString())
                node.asString() == ContractValues.RESET -> Reset
                else -> Reload
            }
    }
}

/** A place in a view for hand-written content. */
public data class ViewSlot(
    val context: String,
    val mode: String,
)

/** The rows that a list view shows, which come from [operation]. */
public data class ViewList(
    val operation: String,
    val columns: List<String> = emptyList(),
    val filters: Map<String, ViewListFilter> = emptyMap(),
    val pageSize: Int? = null,

    /** The filters the view always sends, with the signed-in actor as value (U6.5). */
    val where: List<ViewListWhere> = emptyList(),

    /** Actions offered on each row (U3.10). */
    val actions: Map<String, ViewAction> = emptyMap(),

    /** The view a row opens (U5.11). */
    val open: String? = null,
)

/**
 * A filter that a list view always sends (U6.5).
 *
 * It compares [field] with the signed-in actor, by means of [operator].
 */
public data class ViewListWhere(
    val field: String,
    val operator: String,
    val value: String,
)

/** A filter that the user can set, which compares [field] by means of [operator]. */
public data class ViewListFilter(
    val field: String,
    val operator: String,
)

/**
 * One screen of the application, declared under `views` (presentation profile, U).
 *
 * A view names the operation that loads its data ([load]) or the operation that submits it ([submit]). It has [fields]
 * and [actions], or a [list] of rows.
 */
public data class View(
    val route: String? = null,
    val load: String? = null,
    val submit: String? = null,
    val fields: Map<String, ViewField> = emptyMap(),
    val actions: Map<String, ViewAction> = emptyMap(),

    /** The views shown as tabs of this view, in order (U5.10). */
    val tabs: List<String> = emptyList(),

    val slots: Map<String, ViewSlot> = emptyMap(),
    val dirty: Map<String, Boolean> = emptyMap(),
    val replaceable: Boolean = false,
    val refreshOn: List<String> = emptyList(),
    val list: ViewList? = null,
    val requires: List<String> = emptyList(),
)
