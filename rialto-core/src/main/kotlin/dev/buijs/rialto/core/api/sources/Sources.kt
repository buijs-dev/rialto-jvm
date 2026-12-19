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

package dev.buijs.rialto.core.api.sources

import dev.buijs.rialto.core.api.diagnostics.Code
import dev.buijs.rialto.core.api.diagnostics.Diagnostic
import dev.buijs.rialto.core.api.diagnostics.Location
import dev.buijs.rialto.core.api.diagnostics.hasErrors
import dev.buijs.rialto.core.api.document.LocatedDocument
import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.model.Source
import dev.buijs.rialto.core.api.model.SourceKind
import dev.buijs.rialto.core.diagnostics.Diagnostics
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.sources.remote.RemoteSession
import dev.buijs.rialto.core.sources.sql.SqlSchema
import dev.buijs.rialto.core.utilities.JsonPointer
import dev.buijs.rialto.io.api.localPath
import tools.jackson.databind.JsonNode
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.exists

/**
 * An external document the contract refers to, loaded and ready to look into.
 *
 * A contract does not repeat what an OpenAPI, AsyncAPI or SQL schema already says; it points into it
 * (`api#/paths/~1orders/get`, `db#orders.id`), and this is the form in which such a pointer is resolved.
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
     * For a migrations path, [file] is the directory of the first migration in version order.
     */
    public data class Sql(
        override val name: String,
        override val file: Path,
        val schema: Map<String, SqlTable>,
    ) : SourceContent()
}

/**
 * A reference into a source, `<source>#<location>`, taken apart.
 *
 * [source] is the name under `sources`, [location] the place in that source. For a SQL source the location is
 * `table` or `table.column`, compared in lower case.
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
 * The loaded sources of one contract, and resolution of `<source>#<location>` references into them.
 *
 * This is the bridge between the contract and the documents it builds on: [load] reads every source once, local or
 * remote, and the checks then ask it whether a reference lands, or what is there (a SQL table, an OpenAPI element),
 * without reading files themselves.
 *
 * Loading never fails as a whole. A source that cannot be read is left out and is a finding in [diagnostics]; the
 * others are still loaded, so the checks can go on and one run shows the author every mistake.
 *
 * @property loaded the sources that could be read, by their name under `sources`; one that could not be read is
 *   missing here and is a finding in [diagnostics]
 * @property diagnostics what went wrong while loading, in the order of the sources, followed by the findings about
 *   the lock of the remote sources (`RIALTO-K010`); these can appear even when every source was loaded
 */
public class Sources(
    public val loaded: Map<String, SourceContent>,
    public val diagnostics: List<Diagnostic>,
) {
    /** The result of resolving one reference. */
    public sealed class Resolution {
        /** The source has the location. */
        public data object Resolved : Resolution()

        /** The contract declares no source by that name. */
        public data object UnknownSource : Resolution()

        /** The source is declared but could not be loaded; that was reported already. */
        public data object Unloaded : Resolution()

        /** The source was loaded but has no such location. */
        public data class Missing(
            val source: SourceContent,
        ) : Resolution()
    }

    /**
     * Resolves [reference], `<source>#<location>`, against the sources [declared] by the contract.
     *
     * A document is addressed by JSON Pointer, a SQL schema by `table` or `table.column`, in any case.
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

        val found =
            when (source) {
                is SourceContent.Document -> {
                    source.document.at(ref.location) != null
                }
                is SourceContent.Sql -> {
                    val columns = source.schema[ref.table]?.columns
                    columns != null && (ref.column == null || ref.column in columns)
                }
            }

        return if (found) {
            Resolution.Resolved
        } else {
            Resolution.Missing(source)
        }
    }

    /** Returns the SQL table `<source>#<table>` refers to, or null when the source or table is not there. */
    public fun table(reference: String): SqlTable? {
        val ref = SourceRef.of(reference)
        return (loaded[ref.source] as? SourceContent.Sql)?.schema?.get(ref.table)
    }

    /** Returns the element a document reference points at, or null when the source or element is not there. */
    public fun element(reference: String): JsonNode? {
        val ref = SourceRef.of(reference)
        return (loaded[ref.source] as? SourceContent.Document)?.document?.at(ref.location)
    }

    public companion object {
        /**
         * Loads every source of [contract] and writes the lock of its remote sources.
         *
         * The sources that cannot be read are findings in [Sources.diagnostics], which the caller hands on. A local
         * path is relative to the contract; a URL is a remote source (K4, see [RemoteSources]), read in the [remote]
         * mode through [access]; a SQL path with `*` reads all migrations it matches as one schema. The lock is
         * written only when loading had no errors; a validation uses [open] instead, to wait for its checks.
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
         * A validation calls it after its checks, so a run with any error writes nothing to the lock (K4.5). An
         * unreadable lock is reported here already, after the findings of the sources.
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
     * Loaded [sources] whose lock is not written yet.
     *
     * [finish] writes it unless the run failed, and returns only the new findings of writing it. Call it once.
     */
    internal class Opened(
        val sources: Sources,
        val finish: (failed: Boolean) -> List<Diagnostic>,
    )
}

/**
 * Loads the sources of one contract, one at a time.
 *
 * A source that cannot be loaded gives null and is reported as `RIALTO-S001` at its `path` in the contract. A remote
 * source that cannot be had is reported by [session] instead, with its own codes, or later as part of
 * `RIALTO-K010` when the lock cannot be read.
 */
private class SourceLoader(
    private val contractDocument: LocatedDocument,
    private val session: RemoteSession,
    private val diagnostics: Diagnostics,
) {
    /** The directory of the contract, which a local path is relative to. */
    private val base = contractDocument.file.toAbsolutePath().parent

    fun load(
        name: String,
        source: Source,
    ): SourceContent? {
        val location =
            contractDocument.locate(
                "/${ContractKeys.SOURCES}/${JsonPointer.segment(name)}/${ContractKeys.PATH}",
            )
        return if (source.kind == SourceKind.SQL && '*' in source.path) {
            loadMigrations(name, source, location)
        } else {
            val file =
                try {
                    fileOf(source, location)
                } catch (e: IOException) {
                    unreadable("Source '$name' cannot be read: ${e.message}", location)
                    null
                }

            file?.let { loadFile(name, source, it, location) }
        }
    }

    /**
     * Loads a service's migrations (K1.9) as one schema: the result of all of them, in version order.
     *
     * A directory or migration that cannot be read, or a path that matches no file, is `RIALTO-S001`, like any other
     * source that cannot be read.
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
                SourceContent.Sql(name, files.first().parent, SqlSchema.read(files))
            }
        } catch (e: Exception) {
            unreadable("Source '$name' cannot be read: ${e.message}", location)
            null
        }

    /**
     * Returns the file of [source]: the cached copy of a remote source, or the local file.
     *
     * It is null when a remote source could not be had; that is reported already. A local file is not checked to exist.
     *
     * @throws IOException when the path of a local one is no path on this file system
     */
    private fun fileOf(
        source: Source,
        location: Location,
    ): Path? {
        return if (RemoteSources.isRemote(source.path)) {
            session.resolve(source.path, location)
        } else {
            localPath(base, source.path)
        }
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
                SourceContent.Sql(name, file, SqlSchema.read(listOf(file)))
            } else {
                SourceContent.Document(name, file, LocatedDocument.read(file))
            }
        } catch (e: Exception) {
            unreadable("Source '$name' cannot be read: ${e.message}", location)
            null
        }
    }

    private fun unreadable(
        message: String,
        location: Location,
    ) = diagnostics.error(Code.SOURCE_UNREADABLE, message, location)
}
