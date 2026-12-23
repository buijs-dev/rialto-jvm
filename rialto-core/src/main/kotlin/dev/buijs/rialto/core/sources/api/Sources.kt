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

package dev.buijs.rialto.core.sources.api

import dev.buijs.rialto.core.diagnostics.Diagnostics
import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.diagnostics.api.Diagnostic
import dev.buijs.rialto.core.diagnostics.api.Location
import dev.buijs.rialto.core.diagnostics.api.hasErrors
import dev.buijs.rialto.core.document.Unreadable
import dev.buijs.rialto.core.document.api.LocatedDocument
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.Source
import dev.buijs.rialto.core.model.api.SourceKind
import dev.buijs.rialto.core.sources.remote.RemoteSession
import dev.buijs.rialto.core.sources.sql.SqlSchema
import dev.buijs.rialto.core.utilities.JsonPointer
import dev.buijs.rialto.io.api.localPath
import tools.jackson.databind.JsonNode
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.exists

/**
 * An external document that the contract refers to, loaded so that references into it can be resolved.
 *
 * A contract does not repeat what an OpenAPI, AsyncAPI, JSON Schema or SQL source already says, but points into it. For
 * example: `api#/paths/~1orders/get` or `db#orders.id`.
 */
public sealed class SourceContent {
    public abstract val name: String
    public abstract val file: Path

    /** An OpenAPI, AsyncAPI or JSON Schema document, addressed by JSON Pointer. */
    public data class Document(
        override val name: String,
        override val file: Path,
        val document: LocatedDocument,
    ) : SourceContent()

    /**
     * A SQL schema, addressed by `table` or `table.column`.
     *
     * When the source is a path over migrations, [file] is the directory of the first migration in version order.
     *
     * @property schema the tables by lower-case name, without the names in [ambiguous]
     * @property ambiguous the tables of each name that is in more than one SQL schema. A reference cannot name the
     *   schema, so it resolves to none of them.
     */
    public data class Sql(
        override val name: String,
        override val file: Path,
        val schema: Map<String, SqlTable>,
        val ambiguous: Map<String, List<String>>,
    ) : SourceContent()
}

/**
 * A reference into a source, `<source>#<location>`, split into its two parts.
 *
 * @property source the name of the source under `sources`
 * @property location the place in the source. For a SQL source this is `table` or `table.column`, compared in lower
 *   case.
 */
public data class SourceRef(
    val source: String,
    val location: String,
) {
    /** The table of a SQL location, in lower case. */
    internal val table: String get() = location.substringBefore('.').lowercase()

    /** The column of a SQL location, in lower case, or null when it names only a table. */
    val column: String? get() =
        if ('.' in location) {
            location.substringAfter('.').lowercase()
        } else {
            null
        }

    public companion object {
        public fun of(reference: String): SourceRef =
            SourceRef(reference.substringBefore('#'), reference.substringAfter('#'))
    }
}

/**
 * The loaded sources of one contract, which resolve references of the form `<source>#<location>`.
 *
 * [load] reads every source once, local or remote. The checks then ask this class whether a reference points at
 * something, and what is there, such as a SQL table. They do not read files themselves.
 *
 * A source that cannot be read is missing from [loaded] and reported in [diagnostics]. The other sources are still
 * loaded, so one run shows the author every mistake.
 *
 * @property loaded the sources that could be read, by their name under `sources`
 * @property diagnostics the findings of loading, in the order of the sources. Findings about the lock of the remote
 *   sources come last (`RIALTO-K010`), and can appear even when every source was loaded.
 */
public class Sources(
    public val loaded: Map<String, SourceContent>,
    public val diagnostics: List<Diagnostic>,
) {
    /** The result of resolving one reference. */
    internal sealed class Resolution {
        /** The source has the location. */
        data object Resolved : Resolution()

        /** The contract declares no source by that name. */
        data object UnknownSource : Resolution()

        /** The source is declared but could not be loaded, which was reported already. */
        data object Unloaded : Resolution()

        /** The source has the table in more than one SQL schema, which are the [tables]. */
        data class Ambiguous(
            val source: SourceContent,
            val tables: List<String>,
        ) : Resolution()

        /** The source was loaded but has no such location. */
        data class Missing(
            val source: SourceContent,
        ) : Resolution()
    }

    /**
     * Resolves [reference], of the form `<source>#<location>`, against the sources that the contract [declared].
     *
     * A document is addressed by JSON Pointer. A SQL schema is addressed by `table` or `table.column`, in upper or
     * lower case.
     */
    internal fun resolve(
        reference: String,
        declared: Set<String>,
    ): Resolution {
        val ref = SourceRef.of(reference)
        if (ref.source !in declared) {
            return Resolution.UnknownSource
        }

        val source =
            loaded[ref.source]
                ?: return Resolution.Unloaded

        return when (source) {
            is SourceContent.Document -> found(source, source.document.at(ref.location))
            is SourceContent.Sql -> resolve(ref, source)
        }
    }

    private fun resolve(
        ref: SourceRef,
        source: SourceContent.Sql,
    ): Resolution {
        source.ambiguous[ref.table]?.let { return Resolution.Ambiguous(source, it) }

        val table = source.schema[ref.table]
        return found(source, if (ref.column == null) table else table?.columns?.get(ref.column))
    }

    /** Returns the resolution of a reference to [element] of [source], which is null when the source has none there. */
    private fun found(
        source: SourceContent,
        element: Any?,
    ): Resolution = if (element == null) Resolution.Missing(source) else Resolution.Resolved

    /**
     * Returns the SQL table that [reference] points at.
     *
     * The result is null when the source or the table is not there, or when the table is in more than one SQL schema.
     */
    public fun table(reference: String): SqlTable? {
        val ref = SourceRef.of(reference)
        return (loaded[ref.source] as? SourceContent.Sql)?.schema?.get(ref.table)
    }

    /**
     * Returns the element of a document that [reference] points at, or null when the source or element is not there.
     */
    public fun element(reference: String): JsonNode? {
        val ref = SourceRef.of(reference)
        return (loaded[ref.source] as? SourceContent.Document)?.document?.at(ref.location)
    }

    public companion object {
        /**
         * Loads every source of [contract] and writes the lock of its remote sources.
         *
         * A source that cannot be read is reported in [Sources.diagnostics], which the caller has to pass on. The path
         * of a source decides how it is read:
         * - A local path is relative to the contract.
         * - A URL is a remote source, read in the [remote] mode through [access] ([RemoteSources], K4).
         * - A SQL path with `*` reads all migrations it matches as one schema.
         *
         * The lock is only written when loading had no errors. A validation uses [open] instead, because it writes the
         * lock after its checks.
         */
        public fun load(
            contract: Contract,
            contractDocument: LocatedDocument,
            remote: RemoteMode = RemoteMode.LOCKED,
            access: RemoteAccess = RemoteAccess(),
        ): Sources {
            val opened = open(contract, contractDocument, remote, access)
            val pinned = opened.finish(opened.sources.diagnostics.hasErrors())
            return Sources(opened.sources.loaded, opened.sources.diagnostics + pinned)
        }

        /**
         * Loads the sources like [load], but leaves writing the lock to [Opened.finish].
         *
         * A validation calls [Opened.finish] after its checks, so a run with an error writes nothing to the lock
         * (K4.5). A lock that cannot be read is already reported here, after the findings of the sources.
         */
        internal fun open(
            contract: Contract,
            contractDocument: LocatedDocument,
            remote: RemoteMode,
            access: RemoteAccess,
        ): Opened {
            val diagnostics = Diagnostics()
            val session = RemoteSession(contractDocument.file, remote, diagnostics, access)
            val loader = SourceLoader(contractDocument, session, diagnostics)

            val loaded = mutableMapOf<String, SourceContent>()
            contract.sources.forEach { (name, source) ->
                val loadedSource = loader.load(name, source)
                if (loadedSource != null) {
                    loaded[name] = loadedSource
                }
            }

            session.checkLock()
            return Opened(Sources(loaded, diagnostics.all)) { failed ->
                val before = diagnostics.all.size
                session.finish(failed)
                diagnostics.all.drop(before)
            }
        }
    }

    /**
     * The loaded sources of a run that has not written its lock yet.
     *
     * @property sources the loaded sources
     * @property finish writes the lock unless the run failed, and returns only the new findings of doing so. Call it
     *   once.
     */
    internal class Opened(
        val sources: Sources,
        val finish: (failed: Boolean) -> List<Diagnostic>,
    )
}

/**
 * Loads the sources of one contract, one at a time.
 *
 * A source that cannot be loaded gives null and is reported as `RIALTO-S001` at its `path` in the contract.
 *
 * For a remote source that is not available, [session] reports its own codes instead. When the lock cannot be read, the
 * source is named later in the `RIALTO-K010` about the lock.
 */
private class SourceLoader(
    private val contractDocument: LocatedDocument,
    private val session: RemoteSession,
    private val diagnostics: Diagnostics,
) {
    /** The directory of the contract. A local path is relative to it. */
    private val base = contractDocument.file.toAbsolutePath().parent

    fun load(
        name: String,
        source: Source,
    ): SourceContent? {
        val location =
            contractDocument.locate(
                "/${ContractKeys.SOURCES}/${JsonPointer.segment(name)}/${ContractKeys.PATH}",
            )
        return when (SourcePath.of(source.path, sql = source.kind == SourceKind.SQL)) {
            SourcePath.REMOTE -> {
                session.resolve(source.path, location)?.let { loadFile(name, source, it, location) }
            }
            SourcePath.MIGRATIONS -> {
                loadMigrations(name, source, location)
            }
            SourcePath.FILE -> {
                localFile(name, source, location)?.let { loadFile(name, source, it, location) }
            }
        }
    }

    /**
     * Loads all migrations that the path of [source] matches as one schema, in version order (K1.9).
     *
     * The source is reported as `RIALTO-S001` when its path matches no file, or when a directory or migration cannot be
     * read.
     */
    private fun loadMigrations(
        name: String,
        source: Source,
        location: Location,
    ): SourceContent? =
        try {
            val files = sqlMigrations(base, source.path)
            if (files.isEmpty()) {
                unreadable("Source '$name' matches no migration: ${source.path}", location)
                null
            } else {
                sql(name, files.first().parent, files)
            }
        } catch (e: Exception) {
            unreadable("Source '$name' cannot be read: ${Unreadable.of(e)}", location)
            null
        }

    /**
     * Returns the file of a local [source], which may not exist.
     *
     * The result is null when its path is not valid on this file system, which is reported.
     */
    private fun localFile(
        name: String,
        source: Source,
        location: Location,
    ): Path? =
        try {
            localPath(base, source.path)
        } catch (e: IOException) {
            unreadable("Source '$name' cannot be read: ${Unreadable.of(e)}", location)
            null
        }

    private fun loadFile(
        name: String,
        source: Source,
        file: Path,
        location: Location,
    ): SourceContent? {
        if (!file.exists()) {
            unreadable("Source '$name' not found: ${source.path}", location)
            return null
        }

        return try {
            if (source.kind == SourceKind.SQL) {
                sql(name, file, listOf(file))
            } else {
                SourceContent.Document(name, file, documentOf(source, file))
            }
        } catch (e: Exception) {
            unreadable("Source '$name' cannot be read: ${Unreadable.of(e)}", location)
            null
        }
    }

    /** Reads the SQL of [files] in order, as the source [name] at [file]. */
    private fun sql(
        name: String,
        file: Path,
        files: List<Path>,
    ): SourceContent.Sql {
        val read = SqlSchema.read(files)
        return SourceContent.Sql(name, file, read.tables, read.ambiguous)
    }

    /** Reads the document in [file], which is a local file or the copy of a remote [source]. */
    private fun documentOf(
        source: Source,
        file: Path,
    ): LocatedDocument =
        if (RemoteSources.isRemote(source.path)) {
            LocatedDocument.readRemote(file)
        } else {
            LocatedDocument.read(file)
        }

    private fun unreadable(
        message: String,
        location: Location,
    ) = diagnostics.error(Code.SOURCE_UNREADABLE, message, location)
}
