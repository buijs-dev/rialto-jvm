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

import dev.buijs.rialto.core.document.ContractMapper

/** The types and the OpenAPI document of [MappingTypeChecksTest], and the entries that map between them. */
internal object MappingTypeCases {
    const val TYPES = """
sources:
  api: {kind: openapi, path: api.json, version: 1.0.0, status: current}
types:
  Ref: {kind: value, wraps: uuid}
  Level: {kind: enum, members: [a, b]}
  Link: {kind: entity, identity: [part], properties: {part: {type: Part, relation: reference}}}
  Box: {kind: value, properties: {name: {type: string}}}
  Part: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
  Unit: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
  Either: {kind: union, discriminator: kind, variants: {part: Part, unit: Unit}}
  Summary: {kind: projection, source: Part, properties: [id]}
  Lid: {kind: value, properties: {size: {type: int32}}}
  Shapes: {kind: union, discriminator: kind, variants: {box: Box, lid: Lid}}
  Pair: {kind: entity, identity: [a, b], properties: {a: {type: uuid}, b: {type: string}}}
  Key: {kind: value, properties: {a: {type: uuid}, b: {type: string}}}
  Keyed: {kind: entity, identity: [key], properties: {key: {type: Key}}}
  KeyLink: {kind: entity, identity: [keyed], properties: {keyed: {type: Keyed, relation: reference}}}
  Many:
    kind: entity
    identity: [id]
    properties:
      id: {type: uuid}
      i32: {type: int32}
      i64: {type: int64}
      f64: {type: float64}
      text: {type: string}
      uid: {type: uuid}
      nums: {type: 'list<int32>'}
      texts: {type: 'list<string>'}
      scores: {type: 'map<string, int32>'}
      box: {type: Box}
      crate: {type: Crate}
      crates: {type: 'list<Crate>'}
      level: {type: Level}
      anything: {type: json}
      levels: {type: 'list<Level>'}
      link: {type: Link, relation: reference}
      keyed: {type: Keyed, relation: reference}
  Crate: {kind: value, properties: {name: {type: string}}}
"""

    const val API = $$"""
{
  "openapi": "3.1.0",
  "info": {"title": "api", "version": "1.0.0"},
  "paths": {},
  "components": {
    "schemas": {
      "W": {
        "type": "object",
        "properties": {
          "mails": {"type": "array", "items": {"type": "string", "format": "email", "enum": ["a@example.org"]}},
          "mailMap": {
            "type": "object",
            "additionalProperties": {"type": "string", "format": "email", "enum": ["a@example.org"]}
          },
          "plainMails": {"type": "array", "items": {"type": "string", "format": "email"}},
          "nevers": {"type": "array", "items": {"allOf": [{"type": "string"}, {"type": "integer"}]}},
          "id": {"type": "string", "format": "uuid"},
          "str": {"type": "string"},
          "uuid": {"type": "string", "format": "uuid"},
          "email": {"type": "string", "format": "email"},
          "dateTime": {"type": "string", "format": "date-time"},
          "date": {"type": "string", "format": "date"},
          "time": {"type": "string", "format": "time"},
          "timeLocal": {"type": "string", "format": "time-local"},
          "dateTimeLocal": {"type": "string", "format": "date-time-local"},
          "duration": {"type": "string", "format": "duration"},
          "byte": {"type": "string", "format": "byte"},
          "binary": {"type": "string", "format": "binary"},
          "int64Text": {"type": "string", "format": "int64"},
          "decimalText": {"type": "string", "format": "decimal"},
          "int": {"type": "integer"},
          "int32": {"type": "integer", "format": "int32"},
          "num": {"type": "number"},
          "float": {"type": "number", "format": "float"},
          "double": {"type": "number", "format": "double"},
          "bool": {"type": "boolean"},
          "obj": {"type": "object", "properties": {}},
          "any": {},
          "nullable": {"type": ["string", "null"]},
          "choice": {"type": ["string", "integer"]},
          "enum": {"type": "string", "enum": ["a", "b"]},
          "intEnum": {"type": "integer", "enum": [1, 2]},
          "strings": {"type": "array", "items": {"type": "string"}},
          "numbers": {"type": "array", "items": {"type": "number"}},
          "list": {"type": "array"},
          "nested": {"type": "array", "items": {"type": "array", "items": {"type": "string"}}},
          "parts": {"type": "array", "items": {"type": "object", "properties": {"id": {"type": "string"}}}},
          "v": {"$ref": "#/components/schemas/Obj"},
          "partRefs": {"type": "array", "items": {"$ref": "#/components/schemas/W"}},
          "ref": {"$ref": "#/components/schemas/Obj"},
          "nullRef": {"anyOf": [{"$ref": "#/components/schemas/Obj"}, {"type": "null"}]},
          "allOfRef": {"allOf": [{"$ref": "#/components/schemas/Obj"}]},
          "refs": {"type": "array", "items": {"$ref": "#/components/schemas/Obj"}},
          "refMap": {"type": "object", "additionalProperties": {"$ref": "#/components/schemas/Obj"}},
          "shape": {"$ref": "#/components/schemas/Shape"},
          "counts": {"type": "object", "additionalProperties": {"type": "integer"}},
          "dict": {"type": "object"},
          "texts": {"type": "object", "additionalProperties": {"type": "string"}},
          "intMap": {"type": "object", "additionalProperties": {"type": "integer", "format": "int64"}},
          "nestedMap": {"type": "object", "additionalProperties": {"type": "object", "additionalProperties": {"type": "string"}}},
          "open": {"type": "object", "additionalProperties": true},
          "nullOnly": {"type": "null"},
          "nulls": {"type": "array", "items": {"type": "null"}},
          "never": {"allOf": [{"type": "string"}, {"type": "integer"}]},
          "described": {"description": "Only a description", "x-order": 1},
          "whole": {"allOf": [{"type": "integer"}, {"type": "number"}]},
          "pairKey": {"$ref": "#/components/schemas/PairKey"},
          "keys": {"type": "array", "items": {"$ref": "#/components/schemas/PairKey"}},
          "keyMap": {"type": "object", "additionalProperties": {"$ref": "#/components/schemas/PairKey"}},
          "tree": {"$ref": "#/components/schemas/Tree"},
          "forest": {"type": "array", "items": {"type": "array", "items": {"$ref": "#/components/schemas/Tree"}}},
          "textTree": {"$ref": "#/components/schemas/TextTree"},
          "wideTree": {
            "allOf": [
              {"type": "array", "items": {"$ref": "#/components/schemas/Tree"}},
              {"items": {"$ref": "#/components/schemas/Tree"}}
            ]
          },
          "always": true
        }
      },
      "Wide": {
        "allOf": [
          {"$ref": "#/components/schemas/W"},
          {
            "properties": {
              "ref": {"description": "The box", "x-order": 2},
              "obj": {"type": "object"}
            }
          }
        ]
      },
      "Tree": {"type": ["array", "integer"], "items": {"$ref": "#/components/schemas/Tree"}},
      "TextTree": {"type": "array", "items": {"type": ["string"]}},
      "Obj2": {"type": "object", "properties": {"name": {"type": "string"}}},
      "PairKey": {
        "type": "object",
        "required": ["a", "b"],
        "properties": {"a": {"type": "string", "format": "uuid"}, "b": {"type": "string"}}
      },
      "T": {
        "type": "object",
        "properties": {
          "tRef": {"$ref": "#/components/schemas/Obj2"},
          "tSame": {"$ref": "#/components/schemas/Obj"},
          "tInline": {"type": "object", "properties": {"name": {"type": "string"}}},
          "tRefs": {"type": "array", "items": {"$ref": "#/components/schemas/Obj2"}},
          "tRefMap": {"type": "object", "additionalProperties": {"$ref": "#/components/schemas/Obj2"}},
          "tAny": {},
          "tAnys": {"type": "array", "items": {}},
          "tLinks": {
            "type": "array",
            "items": {"type": "string", "format": "uri", "enum": ["https://example.org"]}
          },
          "tLinkMap": {
            "type": "object",
            "additionalProperties": {"type": "string", "format": "uri", "enum": ["https://example.org"]}
          },
          "tText": {"type": "string"},
          "tTree": {"$ref": "#/components/schemas/Tree"},
          "tDeep": {"type": "array", "items": {"type": "array", "items": {"type": "string"}}},
          "tNull": {"type": "null"},
          "tNever": {"allOf": [{"type": "string"}, {"type": "integer"}]}
        }
      },
      "Obj": {
        "type": "object",
        "properties": {
          "name": {"type": "string"},
          "id": {"type": "string", "format": "uuid"},
          "size": {"type": "integer", "format": "int32"}
        }
      },
      "Shape": {
        "oneOf": [{"$ref": "#/components/schemas/Obj"}],
        "discriminator": {
          "propertyName": "kind",
          "mapping": {"box": "#/components/schemas/Obj", "lid": "#/components/schemas/Obj"}
        }
      }
    }
  }
}
"""

    /**
     * Returns an entry that maps [properties], and ignores every other property of its sides.
     *
     * @param sides the source and the target of the entry
     * @param properties the entries under `properties`, in braces, each with a `source`
     */
    fun entry(
        sides: Pair<String, String>,
        properties: String,
        direction: String = "toTarget",
    ): String {
        val (source, target) = sides
        val mapped = ContractMapper.yaml.readTree(properties)
        val sources = mapped.values().map { it.path("source").asString() }
        val (fromSource, toTarget) =
            listOf(sources, mapped.propertyNames()).map { paths -> paths.map { it.substringBefore('.') }.toSet() }
        val left = namesOf(source) - fromSource + (namesOf(target) - toTarget)
        return "{source: $source, target: $target, direction: $direction, properties: $properties, " +
            "ignore: [${left.joinToString()}]}"
    }

    /** Returns the names of the properties of the type or schema [side]. */
    private fun namesOf(side: String): Set<String> {
        if ('#' !in side) {
            val types = ContractMapper.yaml.readTree(TYPES).path("types")
            return if (side == "One") {
                setOf("id", "v")
            } else {
                types
                    .path(side)
                    .path("properties")
                    .propertyNames()
                    .toSet()
            }
        }

        val schema = ContractMapper.json.readTree(API).at(side.substringAfter('#'))
        val inherited = schema.path("allOf").values().mapNotNull { it.get($$"$ref")?.asString() }
        return (schema.path("properties").propertyNames() + inherited.flatMap(::namesOf)).toSet()
    }
}
