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

/**
 * Where an annotation of Rialto may be written, and the annotations each place takes: the table "Where each
 * annotation goes" of docs/annotations.md, which a test holds against this one. Any other annotation of Rialto on a
 * place is `RIALTO-E003`, as the contract has nothing to hold it.
 *
 * @property title the place, as the table and a finding name it
 */
internal enum class Place(
    val title: String,
    val annotations: List<String>,
) {
    CLASS("a class", listOf("Entity", "Value", "Projection", "Union", "Enum", "Shape")),
    ENUM_CLASS("an enum class or a Java enum", listOf("Enum")),
    VARIANT("a variant of a union", listOf("Entity", "Value", "Variant")),
    MEMBER("a member of an enum in the sealed form", emptyList()),
    ENTITY_PROPERTY("a property of an entity", listOf("Identity") + PROPERTY),
    VALUE_PROPERTY("a property of a value", PROPERTY),
    WRAPPED("the property of a wrapper", listOf("Decimal")),
    SHAPE_PROPERTY("a property of a shape", listOf("Role") + CONSTRAINTS),
    PROJECTION_PROPERTY("a property of a projection", listOf("From")),
    PARAMETER("a parameter of another class", emptyList()),
    ;

    /** What the place takes, as a hint names it: `A property of a projection takes @From`. */
    val takes: String
        get() {
            val names = annotations.map { "@$it" }
            val listed =
                when (names.size) {
                    0 -> "no annotation of Rialto"
                    1 -> names.single()
                    else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
                }

            return title.first().uppercaseChar() + title.substring(1) + " takes " + listed
        }
}

/** The constraints of a property, which a shape may narrow (D3.5). */
private val CONSTRAINTS = listOf("Length", "Range", "Items", "Pattern", "Format")

/** What a property of an entity or a value takes, besides `@Identity` on an entity. */
private val PROPERTY =
    listOf("Owned", "Reference") + CONSTRAINTS +
        listOf("Decimal", "Default", "RequiredWhen", "AbsentWhen", "MinimumOf", "MaximumOf")
