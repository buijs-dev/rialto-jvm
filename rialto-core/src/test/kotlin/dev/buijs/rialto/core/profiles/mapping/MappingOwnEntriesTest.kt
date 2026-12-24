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
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class MappingOwnEntriesTest {
    @Test
    fun `a schema end is the schema itself, whichever reference names it, and never a type of the contract`() {
        // given
        val root = ContractMapper.json.readTree("""{"a": {"type": "object"}, "b": {"type": "object"}}""")
        val a = MappingOwnEntries.End.OfSchema(root.path("a"), "api#/a")

        // expect
        assertThat(a).isEqualTo(MappingOwnEntries.End.OfSchema(root.path("a"), "api#/other"))
        assertThat(a).hasSameHashCodeAs(MappingOwnEntries.End.OfSchema(root.path("a"), "api#/other"))
        assertThat(a).isNotEqualTo(MappingOwnEntries.End.OfSchema(root.path("b"), "api#/b"))
        assertThat(a).isNotEqualTo(MappingOwnEntries.End.Contract("api#/a"))
        assertThat(a.toString()).isEqualTo("api#/a")
        assertThat(MappingOwnEntries.End.Contract("Box").toString()).isEqualTo("Box")
    }
}
