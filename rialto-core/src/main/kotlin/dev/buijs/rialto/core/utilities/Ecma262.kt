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

package dev.buijs.rialto.core.utilities

import com.networknt.schema.regex.ECMAScriptRegularExpressionFactory
import com.networknt.schema.regex.RegularExpressionFactory

/**
 * ECMA-262 regular expressions, the dialect of `pattern` (K2.6): the one engine of this library, for the JSON Schema
 * and for the defaults a contract declares, so both read a pattern the same way.
 */
internal object Ecma262 {
    /** The engine, for the JSON Schema validator. */
    val factory: RegularExpressionFactory = ECMAScriptRegularExpressionFactory.getInstance()

    /** Whether [pattern] matches somewhere in [text], as `pattern` does in JSON Schema; [pattern] must be valid. */
    fun matches(
        pattern: String,
        text: String,
    ): Boolean = factory.getRegularExpression(pattern).matches(text)
}
