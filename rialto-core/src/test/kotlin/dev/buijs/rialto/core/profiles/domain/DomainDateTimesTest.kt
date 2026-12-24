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

import dev.buijs.rialto.core.document.ContractMapper
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import java.nio.file.Files
import java.nio.file.Path

/**
 * Tests that [DomainDateTimes] accepts and rejects the date and time texts as rialto-spec prescribes.
 *
 * The texts are the vectors in `examples/types/date-time-values.json` (K2.13, K2.14). Extra cases cover the zones that
 * only a time zone database can decide (K2.15).
 */
class DomainDateTimesTest {
    @Test
    fun `every type of the vectors has a reader, and every reader a valid and an invalid vector`() {
        // when
        val types = VECTORS.groupBy({ it.type }, { it.valid })

        // then
        assertThat(types.keys).isEqualTo(DomainDateTimes.READERS.keys)
        assertThat(types.values).allSatisfy { assertThat(it).contains(true, false) }
    }

    @TestFactory
    fun `each text of the vectors of rialto-spec is read, or rejected, as the vector says`() =
        VECTORS.map { (type, text, valid, reason) ->
            DynamicTest.dynamicTest("$type $text: $reason") {
                // when
                val read = DomainDateTimes.READERS.getValue(type)(text)

                // then
                assertThat(read).isEqualTo(valid)
            }
        }

    @TestFactory
    fun `the time zone database decides which zone names exist and which offset each has, never corrected`() =
        listOf(
            "2026-10-31T09:30:00+01:00[Europe/Amsterdam]" to true,
            "2026-07-01T09:30:00+02:00[Europe/Amsterdam]" to true,
            // In winter, Amsterdam is +01:00, and no offset is moved to fit.
            "2026-01-31T09:30:00+02:00[Europe/Amsterdam]" to false,
            // At 02:30 on 2026-03-29 the clocks of Amsterdam skip an hour, and on 2026-10-25 they show it twice.
            "2026-03-29T02:30:00+01:00[Europe/Amsterdam]" to false,
            "2026-03-29T02:30:00+02:00[Europe/Amsterdam]" to false,
            "2026-10-25T02:30:00+01:00[Europe/Amsterdam]" to true,
            "2026-10-25T02:30:00+02:00[Europe/Amsterdam]" to true,
            // A name is kept as written, so another case is another name, which the database does not have.
            "2026-10-31T09:30:00+01:00[europe/amsterdam]" to false,
            "2026-10-31T09:30:00+01:00[Mars/Olympus]" to false,
            "2026-10-31T08:30:00Z[UTC]" to true,
            "2026-10-31T09:30:00+01:00[Etc/GMT-1]" to true,
            "2026-10-31T09:30:00+01:00[Etc/GMT+1]" to false,
            // The grammar of RFC 9557 comes first: a part is never . or .., and starts with a letter, . or _.
            "2026-10-31T09:30:00+01:00[Europe/.]" to false,
            "2026-10-31T09:30:00+01:00[Europe/..]" to false,
            "2026-10-31T09:30:00+01:00[1Europe]" to false,
        ).map { (text, valid) ->
            DynamicTest.dynamicTest(text) {
                // when
                val read = DomainDateTimes.READERS.getValue("zonedDateTime")(text)

                // then
                assertThat(read).isEqualTo(valid)
            }
        }

    @TestFactory
    fun `a text with no value is rejected, wherever the grammar or the values fail`() =
        listOf(
            "date" to "2026-02-30",
            "localTime" to "09:60",
            "localDateTime" to "2026-02-30T09:30",
            "offsetDateTime" to "2026-02-30T09:30:00Z",
            "offsetDateTime" to "2026-10-31T09:30:00+01:60",
            "zonedDateTime" to "2026-02-30T09:30:00Z[UTC]",
            "zonedDateTime" to "2026-10-31T09:30:00+01:60[Europe/Amsterdam]",
            "zonedDateTime" to "2026-10-31T09:30:00+01:00[+01:60]",
            // After the zone only tags follow: a second zone is none.
            "zonedDateTime" to "2026-10-31T09:30:00+01:00[Europe/Amsterdam][Asia/Tokyo]",
            "duration" to "P",
            "duration" to "PT",
            "duration" to "P1DT",
            "duration" to "-PT-1S",
            "period" to "-P-1D",
            "period" to "P2147483648Y",
            "period" to "P2147483648M",
        ).map { (type, text) ->
            DynamicTest.dynamicTest("$type $text") {
                // when
                val read = DomainDateTimes.READERS.getValue(type)(text)

                // then
                assertThat(read).isFalse()
            }
        }

    /**
     * One vector of rialto-spec.
     *
     * @property type the date or time type
     * @property text the text to read
     * @property valid whether the text must be accepted
     * @property reason why the text is accepted or rejected
     */
    private data class Vector(
        val type: String,
        val text: String,
        val valid: Boolean,
        val reason: String,
    )

    private companion object {
        /**
         * The vectors of rialto-spec.
         *
         * They are read by the first test that needs them, so that this test fails with a clear message when they are
         * missing.
         */
        val VECTORS: List<Vector> by lazy {
            ContractMapper.json
                .readTree(Files.readString(spec().resolve("examples/types/date-time-values.json")))
                .get("vectors")
                .values()
                .map {
                    Vector(
                        type = it.get("type").asString(),
                        text = it.get("text").asString(),
                        valid = it.get("valid").asBoolean(),
                        reason = it.get("reason").asString(),
                    )
                }
        }

        /**
         * Returns the directory of the rialto-spec that the tests read.
         *
         * @throws IllegalArgumentException when that rialto-spec is too old to have the vectors, with a message on how
         *   to test against a checkout
         */
        fun spec(): Path =
            Path
                .of(
                    requireNotNull(
                        DomainDateTimesTest::class.java.getResource(
                            "/rialto-spec/examples/types/date-time-values.json",
                        ),
                    ) {
                        "The specification has no examples/types/date-time-values.json: publish a newer " +
                            "rialto-spec, or test against a checkout with -Prialto.spec=../rialto-spec"
                    }.toURI(),
                ).parent.parent.parent
    }
}
