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

import dev.buijs.rialto.core.validation.InlineContract
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * Tests the discriminator of a schema that is a variant of a union schema (M2.8, M3.5, M3.10).
 *
 * The union `Pet` in the contract has the discriminator `kind`. The union in the OpenAPI document has `petType`.
 */
class MappingDiscriminatorsTest {
    @TempDir
    lateinit var work: Path

    private val contract by lazy { InlineContract(work = work, files = mapOf("api.json" to API)) }

    @TestFactory
    fun `the discriminator of a union schema and of its variants needs no entry`(): List<DynamicTest> =
        cases(
            """
            - {source: Pet, target: $PET_DTO, direction: both, variants: {cat: CAT, dog: DOG}}
            - source: Cat
              target: $CAT_DTO
              direction: both
              properties:
                name: {source: name}
            - source: Dog
              target: $DOG_DTO
              direction: both
              properties:
                name: {source: name}
            """ to emptyList(),
            // Without variants a union schema is an object like any other, whose discriminator needs a value.
            """
            - source: Cat
              target: $PET_DTO
              direction: toTarget
              ignore: [name]
            """ to listOf("RIALTO-P025 /mappings/0"),
        )

    @TestFactory
    fun `a schema is a variant by the mapping, the oneOf or its own allOf`(): List<DynamicTest> =
        cases(
            // By the discriminator.mapping, and between two schemas, whose constants are no enum mapping.
            """
            - source: $CAT_DTO
              target: $CAT_DTO
              direction: both
              properties:
                name: {source: name}
            """ to emptyList(),
            // Without a mapping: listed under oneOf, or built on the union with allOf.
            """
            - source: Cat
              target: $LISTED
              direction: toTarget
              ignore: [name]
            - source: Cat
              target: $BUILT
              direction: toTarget
              ignore: [name]
            - source: Cat
              target: $ALIAS
              direction: toTarget
              ignore: [name]
            """ to emptyList(),
        )

    @TestFactory
    fun `a nullable reference to a union is that union, in both forms (M2_8, M3_10)`(): List<DynamicTest> =
        cases(
            """
            - {source: $NULLABLE_PET, target: $PET_DTO, direction: toTarget}
            - {source: $FLAGGED_PET, target: $PET_DTO, direction: toTarget}
            """ to listOf("RIALTO-P050 /mappings/0", "RIALTO-P050 /mappings/1"),
            // It is no variant either, so its discriminator needs a value.
            """
            - source: Cat
              target: $NULLABLE_PET
              direction: toTarget
              ignore: [name]
            - source: Cat
              target: $FLAGGED_PET
              direction: toTarget
              ignore: [name]
            """ to listOf("RIALTO-P025 /mappings/0", "RIALTO-P025 /mappings/1"),
            // A schema that adds properties of its own is a variant, also with nullable.
            """
            - source: Cat
              target: $NULLABLE_VARIANT
              direction: toTarget
              properties:
                name: {source: name}
            """ to emptyList(),
        )

    @TestFactory
    fun `an equal name makes no schema a variant`(): List<DynamicTest> =
        cases(
            // No union names it, although it requires a property that is called as a discriminator.
            """
            - source: Cat
              target: $STRAY
              direction: toTarget
              ignore: [name]
            - source: Cat
              target: $SAME_NAME
              direction: toTarget
              ignore: [name]
            """ to listOf("RIALTO-P025 /mappings/0", "RIALTO-P025 /mappings/1"),
            // The discriminator of the schema does not cover a property of the contract with its name.
            """
            - source: $BARE
              target: Sorted
              direction: toTarget
              ignore: [name]
            """ to listOf("RIALTO-P025 /mappings/0"),
        )

    private fun cases(vararg cases: Pair<String, List<String>>): List<DynamicTest> =
        contract.cases(
            cases.associate { (mappings, expected) ->
                TYPES + "mappings:\n" + mappings.trimIndent() to
                    expected
            },
        )

    private companion object {
        const val SCHEMAS = "api#/components/schemas"
        const val PET_DTO = "$SCHEMAS/PetDto"
        const val NULLABLE_PET = "$SCHEMAS/NullablePet"
        const val FLAGGED_PET = "$SCHEMAS/FlaggedPet"
        const val NULLABLE_VARIANT = "$SCHEMAS/NullableVariant"
        const val CAT_DTO = "$SCHEMAS/CatDto"
        const val DOG_DTO = "$SCHEMAS/DogDto"
        const val LISTED = "$SCHEMAS/Listed"
        const val BUILT = "$SCHEMAS/Built"
        const val ALIAS = "$SCHEMAS/Alias"
        const val BARE = "$SCHEMAS/Bare"
        const val STRAY = "$SCHEMAS/Stray"
        const val SAME_NAME = "$SCHEMAS/SameName"

        const val TYPES = """
sources:
  api: {kind: openapi, path: api.json, version: 1.0.0, status: current}
types:
  Cat: {kind: value, properties: {name: {type: string}}}
  Dog: {kind: value, properties: {name: {type: string}}}
  Pet: {kind: union, discriminator: kind, variants: {cat: Cat, dog: Dog}}
  Sorted: {kind: value, properties: {sort: {type: string}}}
"""

        const val API = $$"""
{
  "openapi": "3.1.0",
  "info": {"title": "api", "version": "1.0.0"},
  "paths": {},
  "components": {
    "schemas": {
      "PetDto": {
        "type": "object",
        "required": ["petType"],
        "properties": {"petType": {"type": "string"}},
        "oneOf": [{"$ref": "#/components/schemas/CatDto"}, {"$ref": "#/components/schemas/DogDto"}],
        "discriminator": {
          "propertyName": "petType",
          "mapping": {"CAT": "#/components/schemas/CatDto", "DOG": "DogDto"}
        }
      },
      "NullablePet": {"oneOf": [{"$ref": "#/components/schemas/PetDto"}, {"type": "null"}]},
      "FlaggedPet": {"nullable": true, "allOf": [{"$ref": "#/components/schemas/PetDto"}]},
      "NullableVariant": {
        "nullable": true,
        "allOf": [{"$ref": "#/components/schemas/PetDto"}],
        "properties": {"name": {"type": "string"}}
      },
      "CatDto": {
        "type": "object",
        "required": ["petType", "name"],
        "properties": {"petType": {"type": "string", "enum": ["CAT"]}, "name": {"type": "string"}}
      },
      "DogDto": {
        "type": "object",
        "required": ["petType", "name"],
        "properties": {"petType": {"type": "string", "enum": ["DOG"]}, "name": {"type": "string"}}
      },
      "Open": {
        "type": "object",
        "required": ["sort"],
        "properties": {"sort": {"type": "string"}},
        "discriminator": {"propertyName": "sort"}
      },
      "Choice": {
        "oneOf": [{"$ref": "#/components/schemas/Listed"}, {"$ref": "#/components/schemas/Bare"}],
        "discriminator": {"propertyName": "sort"}
      },
      "Bare": {"type": "object", "properties": {"name": {"type": "string"}}},
      "Listed": {"type": "object", "required": ["sort"], "properties": {"sort": {"type": "string"}}},
      "Built": {"allOf": [{"$ref": "#/components/schemas/Open"}]},
      "Alias": {"$ref": "#/components/schemas/Listed"},
      "Stray": {"type": "object", "required": ["sort"], "properties": {"sort": {"type": "string"}}},
      "SameName": {"type": "object", "required": ["kind"], "properties": {"kind": {"type": "string"}}}
    }
  }
}
"""
    }
}
