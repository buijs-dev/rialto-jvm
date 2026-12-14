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

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import kotlin.io.path.readText

/** Tests the places of the export against the table "Where each annotation goes" of the docs, so neither drifts. */
class PlaceTest {
    @Test
    fun `the docs hold every place with the annotations it takes, in order`() {
        // given
        val section =
            ExportTestBase.DOCS
                .readText()
                .substringAfter(SECTION)
                .substringBefore("\n\n## ")
        val rows = ROW.findAll(section).map { it.groupValues[1] to names(it.groupValues[2]) }.toList()

        // expect
        assertThat(rows).containsExactlyElementsOf(Place.entries.map { it.title to it.annotations })
    }

    @Test
    fun `a hint names what a place takes`() {
        assertThat(Place.MEMBER.takes).isEqualTo("A member of an enum in the sealed form takes no annotation of Rialto")
        assertThat(Place.WRAPPED.takes).isEqualTo("The property of a wrapper takes @Decimal")
        assertThat(Place.VARIANT.takes).isEqualTo("A variant of a union takes @Entity, @ValueObject and @Variant")
    }

    /** Returns the annotations a cell of the table names, without `@`, such as `Entity`; empty for `none`. */
    private fun names(cell: String): List<String> = NAME.findAll(cell).map { it.groupValues[1] }.toList()

    private companion object {
        const val SECTION = "## Where each annotation goes"

        /** Matches a row of the table, `| a place | what it takes |`, but not the header. */
        val ROW = Regex("""^\| ((?!Place )[a-z][^|]*?) \| ([^|]+) \|$""", RegexOption.MULTILINE)

        val NAME = Regex("""`@(\w+)`""")
    }
}
