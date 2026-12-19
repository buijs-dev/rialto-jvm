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

package dev.buijs.rialto.core.api.diagnostics

import dev.buijs.rialto.io.api.relativePath
import java.nio.file.Path

/** The severity of a finding: an [ERROR] fails the run; a [WARNING] is reported, but the contract stays valid. */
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
 * Where a finding was made: a file, a position in it when known, and a JSON Pointer.
 *
 * The position is for a person (`file:line:column`), the pointer for tools, which read it from `--format json`. The
 * text form names the file by its name only, or with [toString] by a path relative to a base.
 */
public data class Location(
    val file: Path,
    val line: Int? = null,
    val column: Int? = null,
    val pointer: String = "",
) {
    override fun toString(): String = text(base = null)

    /**
     * Returns the text form with the file's path relative to [base], the directory of the root of the contract.
     *
     * So two fragments with one name are told apart (K5.5). A file outside [base] is shown with its absolute path.
     */
    internal fun toString(base: Path): String = text(base)

    private fun text(base: Path?): String {
        val name = base?.let(::nameFrom) ?: file.fileName.toString()
        val position = if (line != null) ":$line:${column ?: 1}" else ""
        val path = if (pointer.isEmpty()) "" else " #$pointer"
        return "$name$position$path"
    }

    /** Returns the path of the file relative to [base] when it lies inside it, else its absolute path. */
    private fun nameFrom(base: Path): String {
        val directory = base.toAbsolutePath().normalize()
        val absolute = file.toAbsolutePath().normalize()
        return if (absolute.startsWith(directory)) relativePath(directory, absolute) else absolute.toString()
    }
}

/**
 * One finding: what is wrong ([code], [message]), where ([location]), and optionally how to fix it ([hint]).
 *
 * [toString] is the text form the command line and the Gradle plugin print.
 */
public data class Diagnostic(
    val severity: Severity,
    val code: Code,
    val message: String,
    val location: Location,
    val hint: String? = null,
    /** The requirement this finding enforces, when it differs from the first one of [code]. */
    val requirementOverride: String? = null,
) {
    /** The requirement this finding enforces: its own, else the one of [code]. */
    val requirement: String
        get() = requirementOverride ?: code.requirement

    /** The code as reported, such as `RIALTO-E001`. */
    val id: String
        get() = code.id

    override fun toString(): String = text(base = null)

    /** Returns the text form with the file relative to [base]; see [Location.toString]. */
    public fun toString(base: Path): String = text(base)

    private fun text(base: Path?): String {
        val where = base?.let(location::toString) ?: location.toString()
        val hintLine = hint?.let { "\n  hint: $it" } ?: ""
        return "${severity.label}[$id] $where: $message ($requirement)$hintLine"
    }
}
