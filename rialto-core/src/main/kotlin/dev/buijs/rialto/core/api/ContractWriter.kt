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

package dev.buijs.rialto.core.api

import dev.buijs.rialto.core.api.document.LocatedDocument
import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.io.api.writeAtomically
import tools.jackson.databind.node.ObjectNode
import java.nio.file.Path
import kotlin.io.path.createDirectories

/**
 * Writes a [Contract] as a document of the contract format: the way back from the model to a file.
 *
 * Validation reads documents into the model; this is its counterpart, for code that builds or changes a contract in
 * memory and must hand it on as a document. Reading what it writes gives the same model again, top-level extension
 * keys included. Extension keys deeper in a document are not part of the model: code that changes a contract it read
 * keeps them by changing the document tree it read instead, and writing that with `write(ObjectNode, Path)`.
 */
public object ContractWriter {
    /** Returns the YAML text of [contract], in declaration order, without absent and empty values. */
    public fun write(contract: Contract): String = ContractMapper.yaml.writeValueAsString(contract)

    /** Returns the document tree of [contract]: in declaration order, without absent and empty values. */
    public fun document(contract: Contract): ObjectNode = ContractMapper.yaml.valueToTree(contract)

    /** Writes the document of [contract] to [file], as YAML or JSON by its name; see the overload for documents. */
    public fun write(
        contract: Contract,
        file: Path,
    ): Unit = write(document(contract), file)

    /**
     * Writes [document], the tree of a contract, to [file] as it is: with every key it holds, in their order.
     *
     * It is JSON when the name of [file] ends in `.json`, otherwise YAML, so it reads back as it was written. The
     * directory of [file] is created when needed, and [file] is replaced in one step: a reader never sees a part of it.
     *
     * @throws java.io.IOException when [file] or its directory cannot be written
     */
    public fun write(
        document: ObjectNode,
        file: Path,
    ) {
        file.toAbsolutePath().parent.createDirectories()
        val writer =
            if (LocatedDocument.isJson(file)) {
                ContractMapper.json.writerWithDefaultPrettyPrinter()
            } else {
                ContractMapper.yaml.writer()
            }

        file.writeAtomically(writer.writeValueAsBytes(document))
    }
}
