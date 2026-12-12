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

package dev.buijs.rialto.export

import java.io.InputStream
import java.lang.classfile.ClassFile
import java.lang.module.ModuleDescriptor
import java.lang.module.ModuleFinder
import java.lang.module.ModuleReference
import java.lang.reflect.AccessFlag
import java.util.concurrent.ConcurrentHashMap
import kotlin.jvm.optionals.getOrNull

/**
 * The classes of the JDK the export runs on, as Java imports them: `import module` brings the public top-level classes
 * of the packages a module exports, and of those of the modules it requires transitively (JEP 511); an import with `*`
 * those of a package. The modules are read from the image of the JDK, loaded or not. Of the other modules, the export
 * knows only that of Rialto's annotations.
 */
internal object JavaModules {
    /** The module of `rialto-annotations`, named as its one package, as its jar names it. */
    const val RIALTO = "dev.buijs.rialto.annotations"

    /** The classes of [RIALTO]: its annotations, and the enums of their arguments. */
    private val inRialto = Signature.ALL.keys + setOf("Phase", "RoleKind")

    private val system = ModuleFinder.ofSystem()

    /** Each package of the JDK, with the module that holds it. */
    private val packages: Map<String, ModuleReference> by lazy {
        system.findAll().flatMap { module -> module.descriptor().packages().map { it to module } }.toMap()
    }

    private val inModules = ConcurrentHashMap<String, List<String>>()
    private val inPackages = ConcurrentHashMap<String, Boolean>()

    /**
     * The qualified names of the public classes of the simple name [name] that `import module [module];` brings; null
     * for a module that is neither of the JDK nor [RIALTO], whose classes the export cannot tell.
     */
    fun classes(
        module: String,
        name: String,
    ): List<String>? =
        when {
            module == RIALTO -> listOf("$RIALTO.$name").filter { name in inRialto }
            system.find(module).isEmpty -> null
            else -> inModules.computeIfAbsent("$module/$name") { reads(module).flatMap { exported(it, name) }.sorted() }
        }

    /**
     * Whether `import [path].*;` brings a class of the simple name [name], for a package [path] of the JDK or [RIALTO];
     * null for any other, whose classes the export cannot tell, such as a class whose member types it imports.
     */
    fun brings(
        path: String,
        name: String,
    ): Boolean? =
        when (path) {
            RIALTO -> name in inRialto
            in packages -> inPackage(path, name)
            else -> null
        }

    /** Whether the package [packageName] of the JDK has a public class of the simple name [name]. */
    fun inPackage(
        packageName: String,
        name: String,
    ): Boolean {
        val module = packages[packageName] ?: return false
        return inPackages.getOrPut("$packageName.$name") { isPublic(module, "$packageName.$name") }
    }

    /** Whether [module] has a class of the qualified name [qualified], and that class is public. */
    private fun isPublic(
        module: ModuleReference,
        qualified: String,
    ): Boolean =
        module.open().use { reader ->
            val file = reader.open("${qualified.replace('.', '/')}.class").getOrNull() ?: return false
            val bytes = file.use(InputStream::readAllBytes)
            ClassFile.of().parse(bytes).flags().has(AccessFlag.PUBLIC)
        }

    /** The public classes [name] of the packages that [module] exports to every module. */
    private fun exported(
        module: ModuleReference,
        name: String,
    ): List<String> =
        module
            .descriptor()
            .exports()
            .filterNot { it.isQualified }
            .map { it.source() }
            .filter { inPackage(it, name) }
            .map { "$it.$name" }

    /** [module] and the modules it requires transitively, each once. */
    private fun reads(module: String): Set<ModuleReference> {
        val modules = linkedMapOf<String, ModuleReference>()
        val next = ArrayDeque(listOf(module))
        while (next.isNotEmpty()) {
            val current = system.find(next.removeFirst()).orElseThrow()
            if (modules.putIfAbsent(current.descriptor().name(), current) == null) {
                next +=
                    current
                        .descriptor()
                        .requires()
                        .filter { ModuleDescriptor.Requires.Modifier.TRANSITIVE in it.modifiers() }
                        .map { it.name() }
            }
        }

        return modules.values.toSet()
    }
}
