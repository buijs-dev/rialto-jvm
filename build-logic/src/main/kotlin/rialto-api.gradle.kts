import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation

// The public API of a module, kept as small as it is now:
//
// - explicit API mode: every declaration states its visibility, so nothing becomes public by default;
// - the ABI dump in api/<module>.api: `check` fails when the public API changes and the dump does not
//   (`./gradlew updateKotlinAbi` writes it again, for a change that is meant);
// - checkApiPackages: every public class of the dump is in an `api` package (dev.buijs.rialto.<module>.<feature>.api,
//   or dev.buijs.rialto.<module>.api for a module with one purpose), unless the module names it in
//   `rialtoApi.outsideApi`.
//
// Apply it after the Kotlin plugin.
interface RialtoApiExtension {
    /** Prefixes of the classes, in the form of the dump (`dev/buijs/rialto/cli/MainKt`), that may be public outside `api`. */
    val outsideApi: ListProperty<String>
}

val rialtoApi = extensions.create<RialtoApiExtension>("rialtoApi")

configure<KotlinJvmProjectExtension> {
    explicitApi()
    @OptIn(ExperimentalAbiValidation::class)
    abiValidation()
}

val dump = layout.projectDirectory.file("api/${project.name}.api")

val checkApiPackages = tasks.register("checkApiPackages") {
    group = "verification"
    description = "Checks that every public class of the ABI dump is in an api package."
    val outside = rialtoApi.outsideApi
    inputs.file(dump).withPropertyName("dump")
    inputs.property("outsideApi", outside)
    doLast {
        // A type in the dump: `public final class dev/buijs/rialto/…/Name {`, its members indented below it.
        val declaration = Regex("""^(?:public|protected)\b[^/]*\b(?:class|interface) ((?:[\w$]+/)+[\w$]+)""")
        val misplaced =
            dump.asFile
                .readLines()
                .mapNotNull { declaration.find(it)?.groupValues?.get(1) }
                .filterNot { "/api/" in it }
                .filterNot { name -> outside.get().any(name::startsWith) }
        check(misplaced.isEmpty()) {
            "Public outside an api package (move it under api, or make it internal): ${misplaced.joinToString()}"
        }
    }
}

tasks.named("check") { dependsOn(checkApiPackages) }
