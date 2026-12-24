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

import dev.buijs.rialto.io.api.osMessage
import org.snakeyaml.engine.v2.exceptions.MarkedYamlEngineException
import tools.jackson.core.JacksonException
import tools.jackson.core.TokenStreamLocation
import java.io.IOException

/**
 * The reason why a document cannot be read, and the place where the parser stopped.
 *
 * @property reason the reason, without the place
 * @property line the line in the document, counted from 1, or null when it is not known
 * @property column the column in that line, counted from 1, or null when it is not known
 */
internal data class Unreadable(
    val reason: String,
    val line: Int? = null,
    val column: Int? = null,
) {
    /**
     * Returns the reason with the place, for a finding that is not reported in the document itself.
     *
     * For example: an unreadable source is reported in the contract that refers to it.
     */
    override fun toString(): String = if (line == null) reason else "$reason at line $line, column $column"

    companion object {
        /** The place of an opening bracket in a message of Jackson, which names neither the source nor the line. */
        private val START_MARKER = Regex(""" \(start marker at \[Source: .*]\)""")

        /** Returns the reason and the place from [e], an exception that was thrown while a document was read. */
        fun of(e: Exception): Unreadable =
            when (e) {
                is RefusedContent -> Unreadable(e.reason, e.line, e.column)
                is JacksonException -> of(e)
                // Thrown by the YAML parser itself, when it collects the anchors of a document.
                is MarkedYamlEngineException -> of(e)
                // The system's reason: the message of the exception is often only the path.
                is IOException -> Unreadable(osMessage(e))
                else -> Unreadable(e.message ?: "cannot be read")
            }

        /**
         * Returns the reason and the place from [e], or from the YAML parser when that caused it.
         *
         * The YAML parser knows the place of the mistake, while Jackson only knows the place of the last token.
         */
        private fun of(e: JacksonException): Unreadable =
            when (val yaml = e.cause) {
                is MarkedYamlEngineException -> {
                    of(yaml)
                }
                else -> {
                    // A document that goes over a limit of Jackson, such as 1000 digits in a number, has no location.
                    val location: TokenStreamLocation? = e.location
                    Unreadable(e.originalMessage.replace(START_MARKER, ""), location?.lineNr, location?.columnNr)
                }
            }

        /** Returns the reason and the place from [e], on one line. Its own message spans several lines. */
        private fun of(e: MarkedYamlEngineException): Unreadable {
            val mark = e.problemMark.get()
            val reason = listOfNotNull(e.context, e.problem).joinToString(": ")
            return Unreadable(reason, mark.line + 1, mark.column + 1)
        }
    }
}
