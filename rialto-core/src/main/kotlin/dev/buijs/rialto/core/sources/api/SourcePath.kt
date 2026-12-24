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

/**
 * What the `path` of a source stands for.
 *
 * Loading the sources, pinning the remote ones and listing the inputs of a build all use this, so they agree.
 */
internal enum class SourcePath {
    /** The URL of a remote document (K4). A `*` in a URL has no meaning. */
    REMOTE,

    /** A pattern that matches the migrations of an SQL source (K1.9). */
    MIGRATIONS,

    /** A local file. */
    FILE,

    ;

    companion object {
        /** Returns what [path] stands for, in an SQL source when [sql] is true and otherwise in one of another kind. */
        fun of(
            path: String,
            sql: Boolean,
        ): SourcePath =
            when {
                RemoteSources.isRemote(path) -> REMOTE
                sql && '*' in path -> MIGRATIONS
                else -> FILE
            }
    }
}
