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
 * The names of Rialto's annotations, and of the arguments that the export reads from more than one of them.
 *
 * The annotations are in `dev.buijs.rialto.annotations`, and the names here are their simple names.
 * [AnnotationSignature.ALL] holds the parameters of each annotation under the same name.
 */
internal object AnnotationNames {
    // Annotations -------------------------------------------------------------------------------
    const val ABSENT_WHEN: String = "AbsentWhen"
    const val DECIMAL: String = "Decimal"
    const val DEFAULT: String = "Default"
    const val ENTITY: String = "Entity"
    const val ENUMERATION: String = "Enumeration"
    const val FORMAT: String = "Format"
    const val IDENTITY: String = "Identity"
    const val ITEMS: String = "Items"
    const val LENGTH: String = "Length"
    const val MAXIMUM_OF: String = "MaximumOf"
    const val MINIMUM_OF: String = "MinimumOf"
    const val OWNED: String = "Owned"
    const val PATTERN: String = "Pattern"
    const val PROJECTION: String = "Projection"
    const val RANGE: String = "Range"
    const val REFERENCE: String = "Reference"
    const val REQUIRED_WHEN: String = "RequiredWhen"
    const val ROLE: String = "Role"
    const val SHAPE: String = "Shape"
    const val SOURCE: String = "Source"
    const val UNION: String = "Union"
    const val VALUE_OBJECT: String = "ValueObject"
    const val VARIANT: String = "Variant"

    // Arguments ---------------------------------------------------------------------------------
    const val MEMBERS: String = "members"
    const val VALUE: String = "value"
}
