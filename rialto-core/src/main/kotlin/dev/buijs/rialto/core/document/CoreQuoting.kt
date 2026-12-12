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

package dev.buijs.rialto.core.document

import tools.jackson.dataformat.yaml.util.StringQuotingChecker

/**
 * Decides which texts are written in quotes when [ContractMapper] writes YAML.
 *
 * Quoted are the texts Jackson quotes anyway, and every other text that the YAML 1.2 core schema, which
 * [ContractMapper] reads with, would not read back as the same text: without quotes `0x1F` is the number 31.
 */
internal class CoreQuoting : StringQuotingChecker.Default() {
    override fun needToQuoteName(name: String): Boolean = super.needToQuoteName(name) || isRead(name)

    override fun needToQuoteValue(value: String): Boolean = super.needToQuoteValue(value) || isRead(value)

    /** Whether [text] without quotes reads back as something else: another type, or without one of [DROPPED]. */
    private fun isRead(text: String): Boolean = !JsonYaml.isPlainString(text) || text.any { it in DROPPED }

    private companion object {
        /** The next line and byte order mark characters, which the parser takes for layout. */
        const val DROPPED = "\u0085\uFEFF"
    }
}
