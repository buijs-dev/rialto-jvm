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

package dev.buijs.rialto.export.annotations

/**
 * A place where an annotation of Rialto may be written, with the annotations that the place takes.
 *
 * The places match the table "Where each annotation goes" of docs/annotations.md. A test checks that the two agree.
 *
 * An annotation of Rialto on a place that does not take it is reported as `RIALTO-E003`, because the contract has
 * nothing to hold it.
 *
 * @property title the name of the place in the table and in findings
 * @property annotations the simple names of the annotations of Rialto that the place takes
 */
internal enum class AnnotationPlace(
    val title: String,
    val annotations: List<String>,
) {
    CLASS(
        title = "a class",
        annotations =
            listOf(
                AnnotationNames.ENTITY,
                AnnotationNames.VALUE_OBJECT,
                AnnotationNames.PROJECTION,
                AnnotationNames.UNION,
                AnnotationNames.ENUMERATION,
                AnnotationNames.SHAPE,
            ),
    ),
    ENUM_CLASS(title = "an enum class or a Java enum", annotations = listOf(AnnotationNames.ENUMERATION)),
    VARIANT(
        title = "a variant of a union",
        annotations = listOf(AnnotationNames.ENTITY, AnnotationNames.VALUE_OBJECT, AnnotationNames.VARIANT),
    ),
    MEMBER(title = "a member of an enum in the sealed form", annotations = emptyList()),
    ENTITY_PROPERTY(
        title = "a property of an entity",
        annotations = listOf(AnnotationNames.IDENTITY, AnnotationNames.OWNED) + PROPERTY,
    ),
    VALUE_PROPERTY(title = "a property of a value", annotations = PROPERTY),
    WRAPPED(title = "the property of a wrapper", annotations = listOf(AnnotationNames.DECIMAL)),
    SHAPE_PROPERTY(title = "a property of a shape", annotations = listOf(AnnotationNames.ROLE) + CONSTRAINTS),
    PROJECTION_PROPERTY(title = "a property of a projection", annotations = listOf(AnnotationNames.SOURCE)),
    PARAMETER(title = "a parameter of another class", annotations = emptyList()),
    ;

    /**
     * The sentence with which a hint lists what the place takes, such as `A property of a projection takes @Source`.
     */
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

/** The constraint annotations of a property, which a shape may narrow (D3.5). */
private val CONSTRAINTS =
    listOf(
        AnnotationNames.LENGTH,
        AnnotationNames.RANGE,
        AnnotationNames.ITEMS,
        AnnotationNames.PATTERN,
        AnnotationNames.FORMAT,
    )

/**
 * The annotations that a property of an entity and a property of a value both take.
 *
 * A property of an entity also takes `@Identity` and `@Owned`. A property of a value does not, because a value object
 * owns nothing (D2.4).
 */
private val PROPERTY =
    listOf(AnnotationNames.REFERENCE) + CONSTRAINTS +
        listOf(
            AnnotationNames.DECIMAL,
            AnnotationNames.DEFAULT,
            AnnotationNames.REQUIRED_WHEN,
            AnnotationNames.ABSENT_WHEN,
            AnnotationNames.MINIMUM_OF,
            AnnotationNames.MAXIMUM_OF,
        )
