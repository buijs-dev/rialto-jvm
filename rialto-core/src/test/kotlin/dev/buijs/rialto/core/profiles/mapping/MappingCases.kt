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

/**
 * The types and documents that the mappings of [MappingChecksTest] and [MappingEnumChecksTest] use, and their larger
 * tables of cases.
 */
internal object MappingCases {
    const val TYPES = """
sources:
  api: {kind: openapi, path: api.json, version: 1.0.0, status: current}
  db: {kind: sql, path: schema.sql, dialect: postgresql}
types:
  Status: {kind: enum, members: [a, b]}
  Code: {kind: value, wraps: string}
  Name: {kind: value, properties: {first: {type: string, nullable: true}}}
  Child: {kind: entity, identity: [id], properties: {id: {type: uuid}, name: {type: string}}}
  Thing:
    kind: entity
    identity: [id]
    properties:
      id: {type: uuid}
      state: {type: Status, nullable: true}
      count: {type: int32, nullable: true}
      note: {type: string, nullable: true}
      code: {type: Code, nullable: true}
      parent: {type: Name, nullable: true}
      child: {type: Child, relation: reference, nullable: true}
  Item: {kind: value, properties: {count: {type: int32, nullable: true}}}
  Holder: {kind: value, properties: {name: {type: Name}, id: {type: string}}}
  Named: {kind: value, properties: {name: {type: Name}}}
  Boxes: {kind: union, discriminator: kind, variants: {h: Holder, p: PA}}
  ClosedOpen: {kind: value, properties: {open: {type: Status, nullable: true}}}
  ThingView: {kind: projection, source: Thing, properties: [id, count]}
  ViewOfView: {kind: projection, source: ThingView, properties: [id]}
  Level: {kind: enum, members: [a, b, c]}
  Open: {kind: enum, members: [a, b], extensible: true}
  Levels: {kind: value, properties: {state: {type: Level, nullable: true}, open: {type: Open, nullable: true}}}
  Enums:
    kind: value
    properties:
      inum: {type: Level, nullable: true}
      nullish: {type: Level, nullable: true}
      untyped: {type: Level, nullable: true}
      mixed: {type: Level, nullable: true}
  Stop: {kind: value, properties: {name: {type: string}}}
  Stops: {kind: value, properties: {plain: {type: list<Stop>}, holes: {type: list<Stop?>}}}
  Coded: {kind: value, properties: {state: {type: Code}}}
  Texts: {kind: value, properties: {state: {type: string, nullable: true}}}
  Lists:
    kind: value
    properties:
      items: {type: list<Level>, nullable: true}
      unique: {type: set<Level>, nullable: true}
      keyed: {type: "map<string, Level>", nullable: true}
  TextLists:
    kind: value
    properties:
      items: {type: list<string>, nullable: true}
      unique: {type: set<string>, nullable: true}
      keyed: {type: "map<string, string>", nullable: true}
  Nest: {kind: value, properties: {inner: {type: Levels, nullable: true}}}
  FlagView: {kind: value, properties: {set: {type: boolean, nullable: true}}}
  NullsTarget: {kind: value, properties: {id: {type: string}, text: {type: string}}}
  NullsSource:
    kind: value
    properties: {id: {type: string, nullable: true}, text: {type: string, nullable: true}, x: {type: string, nullable: true}}
  PA: {kind: value, properties: {x: {type: string, nullable: true}}}
  PB: {kind: value, properties: {y: {type: string, nullable: true}}}
  Pay: {kind: union, discriminator: kind, variants: {a: PA, b: PB}}
  PK: {kind: value, properties: {kind: {type: string}, level: {type: Level, nullable: true}}}
  Kinds: {kind: union, discriminator: kind, variants: {k: PK, b: PB}}
shapes:
  PatchName: {source: Name, partial: true, properties: {first: {role: caller}}}
  OpenOnly: {source: Levels, properties: {open: {role: caller}}}
storage:
  Thing:
    table: db#thing
    columns: {id: id, count: count}
    version: version
"""

    /** A union with a value and an enum as its variants. */
    const val ODD = "  Odd: {kind: union, discriminator: kind, variants: {n: Name, s: Status}}\n"

    private const val SQL = "CREATE TABLE thing (id UUID PRIMARY KEY, count INT, version INT);\n"

    private const val API = $$"""
{
  "openapi": "3.1.0",
  "info": {"title": "api", "version": "1.0.0"},
  "paths": {},
  "components": {
    "schemas": {
      "Thing": {
        "type": "object",
        "required": ["id"],
        "properties": {
          "id": {"type": "string"},
          "count": {"type": "integer"},
          "child": {"type": "string"}
        }
      },
      "Versioned": {"type": "object", "properties": {"count": {"type": "integer"}}},
      "Nulls": {
        "type": "object",
        "required": ["id", "text"],
        "properties": {
          "id": {"type": "string"},
          "text": {"type": ["string", "null"]},
          "loose": {"type": "string"},
          "outer": {"type": ["object", "null"], "required": ["inner"], "properties": {"inner": {"type": "string"}}},
          "inside": {"type": "object", "properties": {"deep": {"type": "string"}}}
        }
      },
      "Variant": {
        "type": "object",
        "required": ["kind", "x"],
        "properties": {"kind": {"type": "string"}, "x": {"type": "string"}}
      },
      "Flags": {
        "type": "object",
        "properties": {
          "flag": {"type": "boolean"},
          "oflag": {"type": "boolean", "nullable": true},
          "nflag": {"type": ["boolean", "null"]},
          "aflag": {"anyOf": [{"type": "boolean"}, {"type": "null"}]},
          "lflag": {"$ref": "#/components/schemas/Loop"}
        }
      },
      "Loop": {"$ref": "#/components/schemas/Loop"},
      "Three": {"discriminator": {"propertyName": "kind", "mapping": {"a": "A", "b": "B", "c": "C"}}},
      "A": {"type": "object", "properties": {"kind": {"type": "string"}}},
      "B": {"type": "object", "properties": {"kind": {"type": "string"}}},
      "C": {"type": "object", "properties": {"kind": {"type": "string"}}},
      "NullableThree": {"oneOf": [{"$ref": "#/components/schemas/Three"}, {"type": "null"}]},
      "OfThree": {"allOf": [{"$ref": "#/components/schemas/Three"}]},
      "KindedUnion": {
        "discriminator": {"propertyName": "kind"},
        "oneOf": [{"$ref": "#/components/schemas/Kinded"}, {"$ref": "#/components/schemas/Variant"}]
      },
      "Kinded": {"type": "object", "required": ["kind"], "properties": {"kind": {"type": "string", "enum": ["k"]}}},
      "PlainKinded": {"type": "object", "properties": {"kind": {"type": "string", "enum": ["k"]}}},
      "Typed": {"type": "object", "properties": {"type": {"type": "string", "enum": ["k"]}}},
      "Base": {"type": "object", "properties": {"first": {"type": "string"}}},
      "Diamond": {"allOf": [{"$ref": "#/components/schemas/Base"}, {"$ref": "#/components/schemas/Base"}]},
      "StateEnum": {"type": "string", "enum": ["a", "b", "c"]},
      "Narrowed": {"type": "object", "properties": {"state": {"$ref": "#/components/schemas/StateEnum", "enum": ["a"]}}},
      "Widened": {
        "type": "object",
        "properties": {"state": {"$ref": "#/components/schemas/StateEnum", "enum": ["a", "b", "c", "d"]}}
      },
      "PlainFirst": {"allOf": [
        {"properties": {"state": {"type": "string"}}},
        {"properties": {"state": {"type": "string", "enum": ["a"]}}}
      ]},
      "EnumFirst": {"allOf": [
        {"properties": {"state": {"type": "string", "enum": ["a"]}}},
        {"properties": {"state": {"type": "string"}}}
      ]},
      "Anything": true,
      "Broken": {"type": "object", "properties": {"x": {"$ref": "#/components/schemas/Gone"}}},
      "Levels": {
        "type": "object",
        "properties": {
          "state": {"type": "string", "enum": ["a", "b", "c"]},
          "open": {"type": "string"},
          "nstate": {"anyOf": [{"$ref": "#/components/schemas/StateEnum"}, {"type": "null"}]},
          "three": {"anyOf": [{"type": "string"}, {"type": "integer"}, {"type": "null"}]},
          "one": {"anyOf": [{"$ref": "#/components/schemas/StateEnum"}]},
          "num": {"type": "integer"}
        }
      },
      "Lists": {
        "type": "object",
        "properties": {
          "items": {"type": ["array", "null"], "items": {"$ref": "#/components/schemas/StateEnum"}},
          "unique": {"type": ["array", "null"]},
          "keyed": {"type": ["object", "null"], "additionalProperties": {"$ref": "#/components/schemas/StateEnum"}}
        }
      },
      "Enums": {
        "type": "object",
        "properties": {
          "inum": {"type": "integer", "enum": [1, 2]},
          "nullish": {"type": ["string", "null"], "enum": ["a", "b", "c", null]},
          "untyped": {"enum": ["a", "b", "c"]},
          "mixed": {"enum": ["a", 1]}
        }
      },
      "Pay": {
        "discriminator": {
          "propertyName": "kind",
          "mapping": {"a": "#/components/schemas/Base", "b": "#/components/schemas/Base"}
        }
      },
      "NoMap": {"discriminator": {"propertyName": "kind"}},
      "Holes": {
        "discriminator": {
          "propertyName": "kind",
          "mapping": {"a": "#/components/schemas/Gone", "b": "#Odd", "c": "A"}
        }
      },
      "Nested": {"type": "object", "properties": {"inner": {"$ref": "#/components/schemas/Levels"}}}
    }
  }
}
"""

    /** The documents by the path at which the contract names them. */
    val FILES = mapOf("api.json" to API, "schema.sql" to SQL)

    /** The mappings with enum members, each with the findings it must give (M3.5). */
    val ENUM_MEMBERS: Array<Pair<String, List<String>>> =
        arrayOf(
            """
            - source: api#/components/schemas/Levels
              target: Levels
              direction: both
              properties:
                state: {source: state, members: {a: a, b: a, c: c}}
              ignore: [open, nstate, three, num, one]
            """ to
                listOf(
                    "RIALTO-P050 /mappings/0/properties/state",
                    "RIALTO-P050 /mappings/0/properties/state/members",
                ),
            // A converter converts in its own direction only; the other maps by its members (M2.4).
            """
            - source: api#/components/schemas/Levels
              target: Levels
              direction: both
              properties:
                state: {source: state, converter: {toTarget: parseState}}
              ignore: [open, nstate, three, num, one]
            - source: api#/components/schemas/Levels
              target: Levels
              direction: toTarget
              properties:
                state: {source: state, converter: {toSource: showState}}
              ignore: [open, nstate, three, num, one]
            """ to
                listOf(
                    "RIALTO-P050 /mappings/0/properties/state",
                    "RIALTO-P050 /mappings/1/properties/state",
                ),
            // With a converter back, the members need not be one-to-one.
            """
            - source: api#/components/schemas/Levels
              target: Levels
              direction: both
              properties:
                state: {source: state, members: {a: a, b: a, c: c}, converter: {toSource: showState}}
              ignore: [open, nstate, three, num, one]
            - source: api#/components/schemas/Levels
              target: Levels
              direction: both
              properties:
                state: {source: state, converter: {toTarget: parseState, toSource: showState}}
              ignore: [open, nstate, three, num, one]
            - source: api#/components/schemas/Levels
              target: Levels
              direction: toSource
              properties:
                state: {source: state, converter: {toSource: showState}}
              ignore: [open, nstate, three, num, one]
            """ to emptyList(),
            """
            - source: api#/components/schemas/Levels
              target: Levels
              direction: toTarget
              properties:
                state: {source: state, members: {a: a, b: b, c: c}, unknown: keep}
                open: {source: open, unknown: keep}
              ignore: [nstate, three, one, num]
            """ to
                listOf(
                    "RIALTO-P050 /mappings/0/properties/state/unknown",
                ),
            """
            - source: api#/components/schemas/Levels
              target: Levels
              direction: toTarget
              properties:
                open: {source: open, members: {x: z}, fallback: a}
              ignore: [state, nstate, three, one, num]
            """ to
                listOf(
                    "RIALTO-P050 /mappings/0/properties/open/members/x",
                ),
            """
            - source: api#/components/schemas/Levels
              target: Levels
              direction: toTarget
              properties:
                state: {source: nstate}
              ignore: [nstate, open, state, three, one, num]
            - source: api#/components/schemas/Levels
              target: Levels
              direction: toTarget
              properties:
                state: {source: nstate, members: {a: a, b: b, c: c}}
              ignore: [open, state, three, one, num]
            - source: api#/components/schemas/Levels
              target: Levels
              direction: toTarget
              properties:
                state: {source: three}
              ignore: [open, state, nstate, one, num]
            - source: api#/components/schemas/Levels
              target: Levels
              direction: toTarget
              properties:
                state: {source: num}
              ignore: [open, state, nstate, three, one]
            - source: api#/components/schemas/Levels
              target: api#/components/schemas/Levels
              direction: toTarget
              properties:
                state: {source: state, members: {a: a, b: b, c: c}}
                open: {source: open}
                nstate: {source: nstate, members: {a: a, b: b, c: c}}
                three: {source: three}
                one: {source: one}
                num: {source: num}
            - source: api#/components/schemas/Levels
              target: Levels
              direction: toTarget
              properties:
                state: {source: one}
              ignore: [open, state, nstate, three, num]
            - source: Levels
              target: api#/components/schemas/Levels
              direction: toTarget
              properties:
                state: {source: state, members: {a: a, b: b, c: c}}
                open: {source: open, fallback: a}
              ignore: [nstate, three, one, num]
            """ to
                listOf(
                    // Ignoring a property that is mapped is an error, and the entry is still checked.
                    "RIALTO-P025 /mappings/0/ignore/0",
                    "RIALTO-P050 /mappings/0/properties/state",
                    // An integer is no enum, and corresponds to none (M3.13).
                    "RIALTO-P052 /mappings/3/properties/state",
                ),
            // From 2019-09 on, the keywords next to a $ref count: the state of Narrowed is only a.
            """
            - source: api#/components/schemas/Narrowed
              target: Levels
              direction: toTarget
              properties:
                state: {source: state, members: {a: a}}
              ignore: [open]
            """ to emptyList(),
            // An enum next to a $ref never widens the one it points at: d is no value of StateEnum.
            """
            - source: api#/components/schemas/Widened
              target: Levels
              direction: toTarget
              properties:
                state: {source: state, members: {a: a, b: b, c: c}}
              ignore: [open]
            """ to emptyList(),
            """
            - source: api#/components/schemas/Widened
              target: Levels
              direction: toTarget
              properties:
                state: {source: state, members: {a: a, b: b, c: c, d: a}}
              ignore: [open]
            """ to listOf("RIALTO-P050 /mappings/0/properties/state/members/d"),
            // The schemas of an allOf hold together, in either order: the state of both is the string a.
            """
            - source: api#/components/schemas/PlainFirst
              target: Levels
              direction: toTarget
              properties:
                state: {source: state, members: {a: a}}
              ignore: [open]
            - source: api#/components/schemas/EnumFirst
              target: Levels
              direction: toTarget
              properties:
                state: {source: state, members: {a: a}}
              ignore: [open]
            """ to emptyList(),
            """
            - source: api#/components/schemas/PlainFirst
              target: Levels
              direction: toTarget
              properties:
                state: {source: state}
              ignore: [open]
            - source: api#/components/schemas/EnumFirst
              target: Levels
              direction: toTarget
              properties:
                state: {source: state}
              ignore: [open]
            """ to listOf("RIALTO-P050 /mappings/0/properties/state", "RIALTO-P050 /mappings/1/properties/state"),
            // Two string schemas with enum are an enum mapping too: equal names do not correspond.
            """
            - source: api#/components/schemas/Levels
              target: api#/components/schemas/Levels
              direction: toTarget
              properties:
                state: {source: state}
                open: {source: open}
                nstate: {source: nstate}
                three: {source: three}
                one: {source: one}
                num: {source: num}
            """ to listOf("RIALTO-P050 /mappings/0/properties/state", "RIALTO-P050 /mappings/0/properties/nstate"),
            // Only a string schema with enum is closed: an integer enum has the form of an integer, the null of a nullable
            // enum is no member, and a schema without type whose values are all strings is a string schema.
            """
            - source: api#/components/schemas/Enums
              target: Enums
              direction: toTarget
              properties:
                inum: {source: inum}
                nullish: {source: nullish, members: {a: a, b: b, c: c}}
                untyped: {source: untyped, members: {a: a, b: b, c: c}}
                mixed: {source: mixed}
            """ to listOf("RIALTO-P052 /mappings/0/properties/inum"),
            """
            - source: api#/components/schemas/Enums
              target: Enums
              direction: toTarget
              properties:
                inum: {source: inum}
                untyped: {source: untyped}
                mixed: {source: mixed}
              ignore: [nullish]
            """ to listOf("RIALTO-P050 /mappings/0/properties/untyped", "RIALTO-P052 /mappings/0/properties/inum"),
            // A shape has only the properties it selects: OpenOnly has no state to map onto that of the schema.
            """
            - source: OpenOnly
              target: api#/components/schemas/Levels
              direction: toTarget
              properties:
                open: {source: open, unknown: keep}
              ignore: [state, nstate, three, one, num]
            """ to emptyList(),
        )

    /** The union mappings, each with the findings on its variants (M3.10). */
    val UNION_VARIANTS: Array<Pair<String, List<String>>> =
        arrayOf(
            """
            - source: api#/components/schemas/NoMap
              target: Pay
              direction: toTarget
              variants: {A: a, C: b, B: z}
            - source: Pay
              target: PA
              direction: toTarget
              variants: {a: a, b: b, c: c}
            - source: api#/components/schemas/A
              target: PA
              direction: toTarget
              ignore: [x]
            - source: api#/components/schemas/C
              target: PB
              direction: toTarget
              ignore: [y]
            """ to
                listOf(
                    "RIALTO-P050 /mappings/0/variants/B",
                    "RIALTO-P050 /mappings/1/variants/c",
                ),
            // Each value of the side the values come from has one counterpart, in each direction.
            """
            - {source: api#/components/schemas/Three, target: Pay, direction: toTarget, variants: {a: a, b: b, c: b}}
            - {source: api#/components/schemas/Three, target: Pay, direction: toSource, variants: {a: a, b: b}}
            - {source: api#/components/schemas/Three, target: Pay, direction: toSource, variants: {a: a}}
            - {source: api#/components/schemas/Three, target: Pay, direction: both, variants: {a: a, b: b, c: b}}
            - {source: Pay, target: api#/components/schemas/Three, direction: both, variants: {a: a, b: b}}
            - source: api#/components/schemas/A
              target: PA
              direction: both
              ignore: [x]
            - source: api#/components/schemas/B
              target: PB
              direction: both
              ignore: [y]
            - source: api#/components/schemas/C
              target: PB
              direction: both
              ignore: [y]
            """ to
                listOf(
                    "RIALTO-P050 /mappings/2/variants",
                    "RIALTO-P050 /mappings/3/variants/c",
                    "RIALTO-P050 /mappings/4/variants",
                ),
            // A union mapping may be between two schemas. One that has its discriminator through allOf is a variant.
            """
            - {source: api#/components/schemas/Three, target: api#/components/schemas/NullableThree, direction: toTarget}
            - source: api#/components/schemas/Three
              target: api#/components/schemas/Three
              direction: toTarget
              variants: {a: a, b: b, c: nada, nope: a}
            - {source: api#/components/schemas/OfThree, target: api#/components/schemas/OfThree, direction: toTarget}
            - {source: api#/components/schemas/Three, target: api#/components/schemas/OfThree, direction: toTarget}
            - {source: api#/components/schemas/Loop, target: api#/components/schemas/Loop, direction: toTarget}
            - {source: api#/components/schemas/A, target: api#/components/schemas/A, direction: toTarget}
            - {source: api#/components/schemas/B, target: api#/components/schemas/B, direction: toTarget}
            """ to
                listOf(
                    "RIALTO-P050 /mappings/0",
                    "RIALTO-P050 /mappings/1/variants/c",
                    "RIALTO-P050 /mappings/1/variants/nope",
                ),
            // Each pair of variants has a mapping of its own in each direction (M4.1): B toward PB, and PB toward B.
            """
            - {source: api#/components/schemas/Three, target: Pay, direction: toTarget, variants: {a: a, b: b, c: b}}
            - {source: Pay, target: api#/components/schemas/Three, direction: toTarget, variants: {a: a, b: b}}
            - source: api#/components/schemas/A
              target: PA
              direction: both
              ignore: [x]
            - source: api#/components/schemas/C
              target: PB
              direction: toTarget
              ignore: [y]
            - {source: api#/components/schemas/Three, target: Pay, direction: toSource, variants: {a: a, b: b}}
            """ to
                listOf(
                    "RIALTO-P050 /mappings/0/variants/b",
                    "RIALTO-P050 /mappings/1/variants/b",
                    "RIALTO-P050 /mappings/4/variants/b",
                ),
            // A variant is the schema the discriminator.mapping names, by a $ref or by name, or else the schema named
            // as the value: one that names none has no mapping of its own. A value the side lacks is reported once.
            """
            - {source: api#/components/schemas/Holes, target: Pay, direction: toTarget, variants: {a: a, b: b, c: a, z: b}}
            - source: api#/components/schemas/A
              target: PA
              direction: toTarget
              ignore: [x]
            - {source: api#/components/schemas/NoMap, target: Pay, direction: toTarget, variants: {Nowhere: a}}
            """ to
                listOf(
                    "RIALTO-P050 /mappings/0/variants/z",
                    "RIALTO-P050 /mappings/0/variants",
                    "RIALTO-P050 /mappings/0/variants",
                    "RIALTO-P050 /mappings/2/variants",
                ),
        )
}
