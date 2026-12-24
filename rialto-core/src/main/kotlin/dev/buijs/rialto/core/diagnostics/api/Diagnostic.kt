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

package dev.buijs.rialto.core.diagnostics.api

import dev.buijs.rialto.io.api.relativePath
import java.nio.file.Path

/**
 * The severity of a finding.
 *
 * An [ERROR] fails the run. A [WARNING] is reported, but the contract stays valid.
 */
public enum class Severity(
    /** The name as reported, in text and in `--format json`. */
    public val label: String,
) {
    ERROR("error"),
    WARNING("warning"),
}

/** Returns whether one of these findings is an error. */
public fun Iterable<Diagnostic>.hasErrors(): Boolean = any { it.severity == Severity.ERROR }

/**
 * The place that a finding is about, as a file, a position and a JSON Pointer.
 *
 * The line and column are for people, and are null when the position is not known. The pointer is for tools, which read
 * it from `--format json`.
 *
 * The text form is `<file>:<line>:<column> #<pointer>`. It shows only the name of the file, unless [toString] gets a
 * base directory for a relative path.
 */
public data class Location(
    val file: Path,
    val line: Int? = null,
    val column: Int? = null,
    val pointer: String = "",
) {
    override fun toString(): String = text(base = null)

    /**
     * Returns the text form with the path of the file relative to [base].
     *
     * [base] is the directory of the root of the contract. The path tells two fragments with the same name apart
     * (K5.5). A file outside [base] is shown with its absolute path.
     */
    internal fun toString(base: Path): String = text(base)

    private fun text(base: Path?): String {
        val name = base?.let(::fileFrom) ?: file.fileName.toString()
        val position = if (line != null) ":$line:${column ?: 1}" else ""
        val path = if (pointer.isEmpty()) "" else " #$pointer"
        return "$name$position$path"
    }

    /**
     * Returns the path of the file relative to [base], with `/` as separator.
     *
     * A file outside [base] gives its absolute path.
     */
    public fun fileFrom(base: Path): String {
        val directory = base.toAbsolutePath().normalize()
        val absolute = file.toAbsolutePath().normalize()
        return if (absolute.startsWith(directory)) relativePath(directory, absolute) else absolute.toString()
    }
}

/**
 * One finding about a contract.
 *
 * [code] and [message] say what is wrong, [location] says where, and the optional [hint] says how to fix it. [toString]
 * returns the text that the command line and the Gradle plugin print.
 */
public data class Diagnostic(
    val severity: Severity,
    val code: Code,
    val message: String,
    val location: Location,
    val hint: String? = null,
    /** The requirement this finding enforces, when it differs from the one of [code]. */
    val requirementOverride: String? = null,
) {
    /** The requirement this finding enforces, which is [requirementOverride] or else the one of [code]. */
    val requirement: String
        get() = requirementOverride ?: code.requirement

    /** The code as reported, such as `RIALTO-E001`. */
    val id: String
        get() = code.id

    override fun toString(): String = text(base = null)

    /** Returns the text form with the path of the file relative to [base], see [Location.toString]. */
    public fun toString(base: Path): String = text(base)

    private fun text(base: Path?): String {
        val where = base?.let(location::toString) ?: location.toString()
        val hintLine = hint?.let { "\n  hint: $it" } ?: ""
        return "${severity.label}[$id] $where: $message ($requirement)$hintLine"
    }
}
