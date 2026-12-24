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

package dev.buijs.rialto.core.profiles.domain

import dev.buijs.rialto.core.validation.InlineContract
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** Tests the checks of the domain profile on small contracts, in addition to the shared test contracts. */
class DomainChecksTest {
    @TempDir
    lateinit var work: Path

    @TestFactory
    fun `the bounds and the default of a property admit a value (D3_1)`(): List<DynamicTest> =
        InlineContract(work = work).cases(
            cases =
                mapOf(
                    """
                types:
                  T:
                    kind: value
                    properties:
                      a: {type: list<int32>, minItems: 3, maxItems: 2}
                      b: {type: int32, minimum: 3, maximum: 2}
                      c: {type: int32, minimum: 2, exclusiveMaximum: 2}
                      d: {type: int32, exclusiveMinimum: 2, maximum: 2}
                      e: {type: int32, exclusiveMinimum: 2, exclusiveMaximum: 2}
                      f: {type: int32, minimum: 1, maximum: 2, exclusiveMinimum: 0, exclusiveMaximum: 3}
                      g: {type: list<int32>, minItems: 1, maxItems: 1}
                      h: {type: int32, maximum: 2, exclusiveMaximum: 3}
                      i: {type: int32, minimum: 2, exclusiveMinimum: 1}
                      j: {type: string, nullable: true, default: {value: null, phase: decode}}
                      k: {type: string, default: {value: null, phase: decode}}
                      l: {type: list<int32>, minimumOf: m}
                      m: {type: int32}
                """ to
                        listOf(
                            "RIALTO-P047 /types/T/properties/a/minItems",
                            "RIALTO-P047 /types/T/properties/b/minimum",
                            "RIALTO-P047 /types/T/properties/c/minimum",
                            "RIALTO-P047 /types/T/properties/d/exclusiveMinimum",
                            "RIALTO-P047 /types/T/properties/e/exclusiveMinimum",
                            "RIALTO-P047 /types/T/properties/k/default",
                            "RIALTO-P038 /types/T/properties/l/minimumOf",
                        ),
                ),
        )

    @TestFactory
    fun `the bounds of a number admit a value of its type (D3_1)`(): List<DynamicTest> =
        InlineContract(work = work).cases(
            cases =
                mapOf(
                    // Between two whole numbers lies no int32 or int64.
                    """
                types:
                  T:
                    kind: value
                    properties:
                      a: {type: int32, exclusiveMinimum: 4, exclusiveMaximum: 5}
                      b: {type: int64, minimum: 4.1, maximum: 4.9}
                      c: {type: int32, exclusiveMinimum: 4, exclusiveMaximum: 6}
                      d: {type: int32, minimum: 3.5, maximum: 4}
                      e: {type: int32, minimum: -4.9, maximum: -4.1}
                      f: {type: int32, exclusiveMinimum: 1.0e-999999999, exclusiveMaximum: 1}
                      g: {type: int32, exclusiveMinimum: -1.0e-999999999, exclusiveMaximum: 1}
                      h: {type: int32, minimum: 0.0, maximum: 0}
                      i: {type: int32, minLength: 1, maxLength: 2}
                      j: {type: int32, exclusiveMinimum: -1, maximum: 0.0e+999999999}
                      k: {type: int32, minimum: 4, exclusiveMaximum: 4.5}
                """ to
                        listOf(
                            "RIALTO-P047 /types/T/properties/a/exclusiveMinimum",
                            "RIALTO-P047 /types/T/properties/b/minimum",
                            "RIALTO-P047 /types/T/properties/e/minimum",
                            "RIALTO-P047 /types/T/properties/f/exclusiveMinimum",
                        ),
                    // A bound outside the range of the type leaves no value on its own, and is reported once.
                    """
                types:
                  T:
                    kind: value
                    properties:
                      a: {type: int32, minimum: 3000000000}
                      b: {type: int32, maximum: -3000000000}
                      c: {type: int64, minimum: 3000000000}
                      d: {type: int32, exclusiveMinimum: 2147483647}
                      e: {type: int32, exclusiveMaximum: -2147483648}
                      f: {type: int32, minimum: 2147483647}
                      g: {type: int32, minimum: -3000000000, maximum: 3000000000}
                      h: {type: int32, minimum: 1.0e+999999999, maximum: 2}
                      i: {type: int32, minimum: 2, maximum: -1.0e+999999999}
                """ to
                        listOf(
                            "RIALTO-P047 /types/T/properties/a/minimum",
                            "RIALTO-P047 /types/T/properties/b/maximum",
                            "RIALTO-P047 /types/T/properties/d/exclusiveMinimum",
                            "RIALTO-P047 /types/T/properties/e/exclusiveMaximum",
                            "RIALTO-P047 /types/T/properties/h/minimum",
                            "RIALTO-P047 /types/T/properties/i/maximum",
                        ),
                    // A decimal(p,s) has s fraction digits; a decimal and a float64 have a value between any two bounds.
                    """
                types:
                  Weight: {kind: value, wraps: 'decimal(3,1)'}
                  T:
                    kind: value
                    properties:
                      a: {type: 'decimal(3,1)', exclusiveMinimum: 0.1, exclusiveMaximum: 0.2}
                      b: {type: 'decimal(3,1)', minimum: 100}
                      c: {type: Weight, exclusiveMinimum: 99.9}
                      d: {type: 'decimal(3,2)', exclusiveMinimum: 0.1, exclusiveMaximum: 0.2}
                      e: {type: decimal, exclusiveMinimum: 0.1, exclusiveMaximum: 0.2}
                      f: {type: float64, exclusiveMinimum: 4, exclusiveMaximum: 5}
                """ to
                        listOf(
                            "RIALTO-P047 /types/T/properties/a/exclusiveMinimum",
                            "RIALTO-P047 /types/T/properties/b/minimum",
                            "RIALTO-P047 /types/T/properties/c/exclusiveMinimum",
                        ),
                    // A shape property: its own bounds, and together with those of its source.
                    """
                types:
                  T: {kind: value, properties: {a: {type: int32, exclusiveMinimum: 4}, b: {type: int32}}}
                shapes:
                  S:
                    source: T
                    properties:
                      a: {role: caller, exclusiveMaximum: 5}
                      b: {role: caller, minimum: 3000000000}
                """ to
                        listOf(
                            "RIALTO-P047 /shapes/S/properties/a/exclusiveMaximum",
                            "RIALTO-P047 /shapes/S/properties/b/minimum",
                        ),
                ),
        )

    @TestFactory
    fun `the variants of a union are of one kind, with one identity type and a string discriminator (D2_6, K2_8)`():
        List<DynamicTest> =
        InlineContract(work = work).cases(
            cases =
                mapOf(
                    """
                types:
                  A: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
                  B: {kind: entity, identity: [id], properties: {id: {type: string}}}
                  C: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
                  AB: {kind: union, discriminator: kind, variants: {a: A, b: B}}
                  AC: {kind: union, discriminator: kind, variants: {a: A, c: C}}
                """ to listOf("RIALTO-P002 /types/AB/variants"),
                    """
                types:
                  E: {kind: enum, members: [x]}
                  V: {kind: value, properties: {kind: {type: int32}}}
                  EV: {kind: union, discriminator: kind, variants: {e: E, v: V}}
                """ to
                        listOf(
                            "RIALTO-P002 /types/EV/variants",
                            "RIALTO-P012 /types/V/properties/kind/type",
                        ),
                    // Types are compared as types, not as text.
                    """
                types:
                  A: {kind: entity, identity: [id], properties: {id: {type: 'map<string, int32>'}}}
                  C: {kind: entity, identity: [id], properties: {id: {type: 'map<string,int32>'}}}
                  AC: {kind: union, discriminator: kind, variants: {a: A, c: C}}
                  T: {kind: entity, identity: [id], properties: {id: {type: uuid}, ac: {type: AC, relation: reference}}}
                """ to emptyList(),
                    // An identity that is no property has no type; a reference to the identity type of C stays valid.
                    """
                types:
                  Key: {kind: value, wraps: string}
                  A: {kind: entity, identity: [nope], properties: {id: {type: uuid}}}
                  C: {kind: entity, identity: [id], properties: {id: {type: Key}}}
                  AC: {kind: union, discriminator: kind, variants: {a: A, c: C}}
                  T: {kind: entity, identity: [id], properties: {id: {type: uuid}, c: {type: Key, relation: reference}}}
                """ to
                        listOf(
                            "RIALTO-P001 /types/A/identity/0",
                            "RIALTO-P002 /types/AC/variants",
                        ),
                    // A variant is an object, which holds the discriminator: one that wraps a scalar cannot.
                    """
                types:
                  Code: {kind: value, wraps: string}
                  Dot: {kind: value}
                  Shape: {kind: union, discriminator: kind, variants: {code: Code, dot: Dot}}
                """ to listOf("RIALTO-P002 /types/Shape/variants/code"),
                ),
        )

    @TestFactory
    fun `an identity does not lead back to its own entity (D2_2)`(): List<DynamicTest> =
        InlineContract(work = work).cases(
            cases =
                mapOf(
                    // The default is checked too: it ends where the identity does.
                    """
                types:
                  Node: {kind: entity, identity: [self], properties: {self: {type: Node, relation: reference}}}
                  V: {kind: value, properties: {n: {type: Node, relation: reference, default: {value: x, phase: business}}}}
                """ to listOf("RIALTO-P001 /types/Node/identity/0"),
                    // Over two entities, at the property that leads back; C leads to the circle and is not on it.
                    """
                types:
                  A: {kind: entity, identity: [no, b], properties: {no: {type: int32}, b: {type: B, relation: reference}}}
                  B: {kind: entity, identity: [a], properties: {a: {type: A, relation: reference}}}
                  C: {kind: entity, identity: [a], properties: {a: {type: A, relation: reference}}}
                """ to
                        listOf(
                            "RIALTO-P001 /types/A/identity/1",
                            "RIALTO-P001 /types/B/identity/0",
                        ),
                    // Through a collection, a value object, a projection or a union.
                    """
                types:
                  L: {kind: entity, identity: [all], properties: {all: {type: list<L>, relation: reference}}}
                  V: {kind: value, properties: {e: {type: E, relation: reference}}}
                  E: {kind: entity, identity: [v], properties: {v: {type: V}}}
                  P: {kind: projection, source: F, properties: [next]}
                  F: {kind: entity, identity: [p], properties: {p: {type: P}, next: {type: F, relation: reference}}}
                  U: {kind: union, discriminator: kind, variants: {g: G, h: H}}
                  G: {kind: entity, identity: [u], properties: {u: {type: U, relation: reference}}}
                  H: {kind: entity, identity: [u], properties: {u: {type: U, relation: reference}}}
                """ to
                        listOf(
                            "RIALTO-P001 /types/L/identity/0",
                            "RIALTO-P001 /types/E/identity/0",
                            "RIALTO-P001 /types/F/identity/0",
                            "RIALTO-P001 /types/G/identity/0",
                            "RIALTO-P001 /types/H/identity/0",
                        ),
                    // The identity of another entity is fine, as is a reference back outside the identity, and a
                    // value object that holds itself.
                    """
                types:
                  Order: {kind: entity, identity: [id], properties: {id: {type: uuid}, first: {type: Line, relation: reference}}}
                  Line:
                    kind: entity
                    identity: [order, no]
                    properties: {order: {type: Order, relation: reference}, no: {type: int32}}
                  Tree: {kind: value, properties: {children: {type: list<Tree>}}}
                  Plant: {kind: entity, identity: [tree], properties: {tree: {type: Tree}}}
                """ to emptyList(),
                ),
        )

    @TestFactory
    fun `a relation is to entities, and ownership is single and has no cycle (D3_4, D3_9)`(): List<DynamicTest> =
        InlineContract(work = work).cases(
            cases =
                mapOf(
                    """
                types:
                  V: {kind: value, properties: {x: {type: int32}}}
                  W: {kind: value, properties: {x: {type: int32}}}
                  VW: {kind: union, discriminator: kind, variants: {v: V, w: W}}
                  Key: {kind: value, wraps: string}
                  A: {kind: entity, identity: [k, n], properties: {k: {type: Key}, n: {type: int32}}}
                  T:
                    kind: entity
                    identity: [id]
                    properties:
                      id: {type: uuid}
                      vw: {type: VW, relation: reference}
                      key: {type: Key, relation: reference}
                """ to
                        listOf(
                            "RIALTO-P049 /types/T/properties/vw/relation",
                            "RIALTO-P049 /types/T/properties/key/relation",
                        ),
                    """
                types:
                  A:
                    kind: entity
                    identity: [id]
                    properties:
                      id: {type: uuid}
                      b: {type: B, relation: owned}
                      c: {type: C, relation: owned}
                  B:
                    kind: entity
                    identity: [id]
                    properties:
                      id: {type: uuid}
                      d: {type: D, relation: owned}
                  C:
                    kind: entity
                    identity: [id]
                    properties:
                      id: {type: uuid}
                      d: {type: list<D>, relation: reference}
                  D: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
                """ to emptyList(),
                    // Z owns A, which reaches D along two paths: D is owned through two types, and there is no cycle.
                    """
                types:
                  Z:
                    kind: entity
                    identity: [id]
                    properties:
                      id: {type: uuid}
                      a: {type: A, relation: owned}
                  A:
                    kind: entity
                    identity: [id]
                    properties:
                      id: {type: uuid}
                      b: {type: B, relation: owned}
                      c: {type: C, relation: owned}
                  B:
                    kind: entity
                    identity: [id]
                    properties:
                      id: {type: uuid}
                      d: {type: D, relation: owned}
                  C:
                    kind: entity
                    identity: [id]
                    properties:
                      id: {type: uuid}
                      d: {type: D, relation: owned}
                  D: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
                """ to listOf("RIALTO-P048 /types/C/properties/d/relation"),
                ),
        )

    @TestFactory
    fun `a shape narrows the constraints of its source, never widens them (D3_5)`(): List<DynamicTest> =
        InlineContract(work = work).cases(
            cases =
                mapOf(
                    """
                types:
                  T:
                    kind: entity
                    identity: [id]
                    properties:
                      id: {type: uuid}
                      p1: {type: int32, minimum: 1}
                      p2: {type: int32, exclusiveMinimum: 1}
                      p3: {type: int32, minimum: 1}
                      p4: {type: int32, minimum: 2}
                      p5: {type: int32, exclusiveMinimum: 2}
                      p6: {type: int32, minimum: 2}
                      p7: {type: int32, maximum: 1}
                      p8: {type: int32, exclusiveMaximum: 2}
                      p9: {type: int32, maximum: 5}
                      p10: {type: int32, maximum: 1}
                      p11: {type: int32, exclusiveMaximum: 1}
                      p12: {type: int32, maximum: 5}
                      p13: {type: int32, multipleOf: 2}
                      p14: {type: decimal, multipleOf: 0.5}
                      p15: {type: int32}
                      p16: {type: int32, exclusiveMinimum: 1}
                      p17: {type: int32, exclusiveMaximum: 5}
                      p18: {type: decimal, multipleOf: 1e-99999999}
                      p19: {type: decimal, multipleOf: 3e-99999999}
                shapes:
                  S:
                    source: T
                    properties:
                      p1: {role: caller, minimum: 0}
                      p2: {role: caller, minimum: 1}
                      p3: {role: caller, minimum: 2}
                      p4: {role: caller, exclusiveMinimum: 1}
                      p5: {role: caller, exclusiveMinimum: 1}
                      p6: {role: caller, exclusiveMinimum: 5}
                      p7: {role: caller, maximum: 2}
                      p8: {role: caller, maximum: 2}
                      p9: {role: caller, maximum: 2}
                      p10: {role: caller, exclusiveMaximum: 2}
                      p11: {role: caller, exclusiveMaximum: 2}
                      p12: {role: caller, exclusiveMaximum: 2}
                      p13: {role: caller, multipleOf: 3}
                      p14: {role: caller, multipleOf: 1.5}
                      p15: {role: caller, multipleOf: 2}
                      p16: {role: caller, minimum: 2}
                      p17: {role: caller, maximum: 2}
                      p18: {role: caller, multipleOf: 5}
                      p19: {role: caller, multipleOf: 5}
                """ to
                        listOf(
                            "RIALTO-P014 /shapes/S/properties/p1/minimum",
                            "RIALTO-P014 /shapes/S/properties/p2/minimum",
                            "RIALTO-P014 /shapes/S/properties/p4/exclusiveMinimum",
                            "RIALTO-P014 /shapes/S/properties/p5/exclusiveMinimum",
                            "RIALTO-P014 /shapes/S/properties/p7/maximum",
                            "RIALTO-P014 /shapes/S/properties/p8/maximum",
                            "RIALTO-P014 /shapes/S/properties/p10/exclusiveMaximum",
                            "RIALTO-P014 /shapes/S/properties/p11/exclusiveMaximum",
                            "RIALTO-P014 /shapes/S/properties/p13/multipleOf",
                            "RIALTO-P014 /shapes/S/properties/p19/multipleOf",
                        ),
                    // An enum has no property to narrow: the one a shape takes of it does not resolve (K1.2).
                    """
                types:
                  E: {kind: enum, members: [x]}
                shapes:
                  S: {source: E, properties: {x: {role: caller}}}
                """ to listOf("RIALTO-K004 /shapes/S/properties/x"),
                    // minItems and maxItems count the elements of a JSON array, a list or a set: a map is an object.
                    """
                types:
                  T:
                    kind: value
                    properties:
                      list: {type: list<string>}
                      set: {type: set<string>}
                      map: {type: 'map<string, int32>'}
                shapes:
                  S:
                    source: T
                    properties:
                      list: {role: caller, minItems: 1}
                      set: {role: caller, maxItems: 2}
                      map: {role: caller, minItems: 1}
                """ to listOf("RIALTO-P014 /shapes/S/properties/map/minItems"),
                ),
        )

    @TestFactory
    fun `the bounds of a shape property admit a value, together with those of its source (D3_1)`(): List<DynamicTest> =
        InlineContract(work = work).cases(
            cases =
                mapOf(
                    """
                types:
                  T:
                    kind: value
                    properties:
                      a: {type: int32}
                      b: {type: string, maxLength: 10}
                      c: {type: list<int32>, minItems: 5}
                      d: {type: decimal, exclusiveMaximum: 3.0}
                      e: {type: int32, minimum: 1, maximum: 9}
                shapes:
                  S:
                    source: T
                    properties:
                      a: {role: caller, minimum: 20, maximum: 15}
                      b: {role: caller, minLength: 11}
                      c: {role: caller, maxItems: 4}
                      d: {role: caller, minimum: 3}
                      e: {role: caller, minimum: 2, maximum: 2}
                """ to
                        listOf(
                            "RIALTO-P047 /shapes/S/properties/a/minimum",
                            "RIALTO-P047 /shapes/S/properties/b/minLength",
                            "RIALTO-P047 /shapes/S/properties/c/maxItems",
                            "RIALTO-P047 /shapes/S/properties/d/minimum",
                        ),
                    // Bounds of the type that contradict each other are reported there only.
                    """
                types:
                  T: {kind: value, properties: {a: {type: int32, minimum: 3, maximum: 2}}}
                shapes:
                  S: {source: T, properties: {a: {role: caller}}}
                """ to listOf("RIALTO-P047 /types/T/properties/a/minimum"),
                ),
        )

    @TestFactory
    fun `a create shape covers each required property, unless storage supplies it (D4_2)`(): List<DynamicTest> =
        InlineContract(
            work = work,
            files =
                mapOf(
                    "schema.sql" to
                        "CREATE TABLE t (id UUID PRIMARY KEY, name TEXT, owner_id TEXT, tenant_id TEXT);\n" +
                        "CREATE TABLE tag (id UUID PRIMARY KEY);\n" +
                        "CREATE TABLE t_tag (t_id UUID, tag_id UUID);\n",
                ),
        ).cases(
            cases =
                mapOf(
                    """
                sources:
                  db: {kind: sql, path: schema.sql, dialect: postgresql}
                types:
                  Tag: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
                  T:
                    kind: entity
                    identity: [id]
                    properties:
                      id: {type: uuid}
                      name: {type: string}
                      owner: {type: string}
                      tags: {type: list<Tag>, relation: reference}
                storage:
                  Tag: {table: db#tag, columns: {id: id}}
                  T:
                    table: db#t
                    columns: {id: id, name: name, owner: owner_id}
                    scope:
                    - {column: tenant_id, source: tenant}
                    links:
                      tags: {table: db#t_tag, ownerKey: t_id, targetKey: tag_id, onDelete: cascade}
                shapes:
                  CreateT:
                    source: T
                    command: create
                    properties:
                      id: {role: caller}
                """ to
                        listOf(
                            "RIALTO-P046 /shapes/CreateT/properties",
                            "RIALTO-P046 /shapes/CreateT/properties",
                            "RIALTO-P046 /shapes/CreateT/properties",
                        ),
                ),
        )
}
